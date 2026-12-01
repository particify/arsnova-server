/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import jakarta.persistence.EntityManager
import jakarta.persistence.PersistenceContext
import java.security.SecureRandom
import java.time.Instant
import java.util.UUID
import net.particify.arsnova.core4.common.AuditMetadata
import net.particify.arsnova.core4.common.AuditMetadataUuidV7
import net.particify.arsnova.core4.questionnaire.answer.Answer
import net.particify.arsnova.core4.questionnaire.content.Content
import net.particify.arsnova.core4.questionnaire.content.TemplateCredit
import net.particify.arsnova.core4.questionnaire.questionnaire.Questionnaire
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnairePublishingMode
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnaireType
import net.particify.arsnova.core4.questionnaire.round.Round
import net.particify.arsnova.core4.room.Room
import net.particify.arsnova.core4.system.migration.v3.Answer as AnswerV3
import net.particify.arsnova.core4.system.migration.v3.Content as ContentV3
import net.particify.arsnova.core4.system.migration.v3.ContentGroup as ContentGroupV3
import net.particify.arsnova.core4.system.migration.v3.ContentGroupTemplate as ContentGroupTemplateV3
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import org.springframework.web.client.RestClientException
import tools.jackson.databind.JsonNode

/**
 * A content listed by several groups becomes an independent copy in each of them, answers included.
 * The first group by ID keeps the content's ID, the others derive one from both IDs.
 */
@Component
@ConditionalOnBooleanProperty(name = ["persistence.v3-migration.enabled"])
class QuestionnaireMigrator(
    @PersistenceContext private val entityManager: EntityManager,
    private val couchdbMigrator: CouchdbMigrator,
    private val tombstoneUsers: TombstoneUsers,
) {
  private val logger = LoggerFactory.getLogger(this::class.java)
  private val randomGenerator = SecureRandom()

  /** Templates share the questionnaire table, but have no room. */
  @Transactional
  fun migrate() {
    logger.info("Migrating ContentGroup data...")
    val count =
        entityManager
            .createQuery(
                "SELECT COUNT(q) FROM Questionnaire q WHERE q.roomId IS NOT NULL",
                Long::class.javaObjectType)
            .singleResult
    if (count > 0) {
      logger.warn("Questionnaire table holds series ({}), skipping migration.", count)
      return
    }
    val mapper = QuestionnaireFormatMapper()
    val writtenContentIds = mutableSetOf<UUID>()
    Prefetcher(PREFETCH_SERIES, ::fetchSeries).use { prefetcher ->
      couchdbMigrator.migrate<ContentGroupV3>(
          onPage = { docs -> prefetcher.schedule(docs.map(SeriesRef::of)) }) {
            migrateGroup(it, mapper, writtenContentIds, prefetcher)
            entityManager.flush()
            // Later flushes would otherwise dirty-check every earlier series of the page again.
            entityManager.clear()
            null
          }
    }
    mapper.logDroppedTextSummary()
  }

  /**
   * Runs ahead of the series being migrated, so it only reads CouchDB, and leaves the documents
   * unconverted for the migrating thread. It fetches the answers of every content found, as which
   * of them map is decided while migrating.
   */
  private fun fetchSeries(series: SeriesRef): SeriesDocuments {
    val contents = couchdbMigrator.fetchDocumentsByIds(series.contentIds)
    return SeriesDocuments(
        contents, findAnswersByContentIds(contents.map { it.path("_id").asString() }))
  }

  private fun migrateGroup(
      group: ContentGroupV3,
      mapper: QuestionnaireFormatMapper,
      writtenContentIds: MutableSet<UUID>,
      prefetcher: Prefetcher<SeriesRef, SeriesDocuments>,
  ) {
    val id = UuidHelper.stringToUuid(group.id)!!
    val room =
        UuidHelper.stringToUuid(group.roomId)?.let { entityManager.find(Room::class.java, it) }
    if (room == null) {
      logger.warn("Series {} skipped: room {} not found.", group.id, group.roomId)
      return
    }
    val context = GroupContext(group, room.auditMetadata.createdBy!!, mapper, writtenContentIds)
    val questionnaire = newQuestionnaire(id, room, context)
    val documents = prefetcher.take(SeriesRef(group.id, group.contentIds.distinct()))
    val sources = documents.contents.map { couchdbMigrator.toDocument<ContentV3>(it) }
    val contents = migrateContents(questionnaire, sources, context)
    val answers =
        contents.map { content ->
          val answerDocs = documents.answers.getValue(content.source.id)
          mapAnswers(content, answerDocs.map { couchdbMigrator.toDocument<AnswerV3>(it) }, mapper)
        }
    questionnaire.contents.addAll(contents.map { it.content })
    // Before the tombstone insert, whose automatic flush would otherwise order it unpredictably.
    entityManager.persist(questionnaire)
    tombstoneUsers.createMissing(firstAnswerAt(answers.flatten()))
    val liveContentId = liveContentId(group, contents)
    contents.zip(answers).forEach { (migrated, contentAnswers) ->
      val live = migrated.source.id == liveContentId
      val round = migrateRoundsAndAnswers(migrated, contentAnswers, live, context)
      if (live) questionnaire.activeRound = round
    }
    questionnaire.publishedUpToContent = publishedUpToContent(group, contents)
    writtenContentIds += contents.map { it.content.id!! }
  }

  private fun newQuestionnaire(id: UUID, room: Room, context: GroupContext): Questionnaire {
    val group = context.group
    val type = QuestionnaireFormatMapper.questionnaireType(group.groupType)
    return Questionnaire(
        id = id,
        roomId = room.id,
        name = uniqueName(room.id!!, context.mapper.truncateName(group.id, group.name), context),
        type = type,
        published = group.published,
        publishingMode = publishingMode(group),
        statisticsPublished = group.statisticsPublished,
        correctOptionsPublished = group.correctOptionsPublished,
        // Only quizzes have a leaderboard, which a quiz without the setting has enabled.
        leaderboardEnabled = type == QuestionnaireType.QUIZ && group.leaderboardEnabled != false,
        auditMetadata =
            AuditMetadata(
                createdBy = context.ownerId,
                createdAt = group.creationTimestamp ?: room.auditMetadata.createdAt,
                updatedAt = group.updateTimestamp),
        sourceTemplateId = UuidHelper.stringToUuid(group.templateId))
  }

  /** Series names in v3 data are not always unique within a room, shortened or not. */
  private fun uniqueName(roomId: UUID, name: String, context: GroupContext): String {
    val taken =
        entityManager
            .createQuery(
                "SELECT q.name FROM Questionnaire q WHERE q.roomId = :roomId", String::class.java)
            .setParameter("roomId", roomId)
            .resultList
            .toSet()
    if (name !in taken) return name
    logger.debug("Name of series {} made unique.", context.group.id)
    return generateSequence(2) { it + 1 }
        .map {
          val suffix = " ($it)"
          name.take(Questionnaire.MAX_NAME_LENGTH - suffix.length) + suffix
        }
        .first { it !in taken }
  }

  private fun migrateContents(
      questionnaire: Questionnaire,
      sources: List<ContentV3>,
      context: GroupContext
  ): List<MigratedContent> {
    val contentIds = context.group.contentIds.distinct()
    (contentIds - sources.map { it.id }.toSet()).forEach {
      logger.warn("Content {} listed by series {} not found.", it, context.group.id)
    }
    val attributions = templateAttributions(sources)
    return sources.mapNotNull { source ->
      context.mapper.mapContent(source)?.let {
        val id = contentId(source.id, context.group.id, context.writtenContentIds)
        val content = newContent(id, source, it, questionnaire, context)
        content.sourceTemplateId
            ?.let { templateId -> attributions[templateId] }
            ?.let { attribution ->
              content.sourceTemplateLicenseId = attribution.licenseId
              content.sourceTemplateAttribution = attribution.attribution
            }
        MigratedContent(source, it, content)
      }
    }
  }

  /** Read from CouchDB, so that a content still attributes a template which was skipped. */
  private fun templateAttributions(contents: List<ContentV3>): Map<UUID, TemplateCredit> =
      couchdbMigrator
          .fetchByIds<ContentGroupTemplateV3>(contents.mapNotNull { it.groupTemplateId }.distinct())
          .associate { UuidHelper.stringToUuid(it.id)!! to it.templateAttribution() }

  private fun newContent(
      id: UUID,
      source: ContentV3,
      mapped: MappedContent,
      questionnaire: Questionnaire,
      context: GroupContext,
  ): Content {
    val content =
        mapped.toContent(
            id,
            questionnaire,
            AuditMetadata(
                createdBy = context.ownerId,
                createdAt = source.creationTimestamp ?: questionnaire.auditMetadata.createdAt,
                updatedAt = source.updateTimestamp))
    content.sourceTemplateId = UuidHelper.stringToUuid(source.groupTemplateId)
    content.sourceContentId = UuidHelper.stringToUuid(source.templateId)
    return content
  }

  /** Only the last round, which is returned as the active one, can still be open. */
  private fun migrateRoundsAndAnswers(
      migrated: MigratedContent,
      answers: List<MigratedAnswer>,
      live: Boolean,
      context: GroupContext
  ): Round {
    val roundCount =
        maxOf(
            roundNo(migrated.source.state?.round),
            answers.maxOfOrNull { roundNo(it.source.round) } ?: 1)
    val earliestAnswers =
        answers
            .groupBy { roundNo(it.source.round) }
            .mapValues { (_, it) ->
              it.mapNotNull { answer -> answer.source.creationTimestamp }.minOrNull()
            }
    val rounds =
        (1..roundCount).map {
          Round(
              content = migrated.content,
              roundNo = it,
              closed = true,
              answeringStartedAt = earliestAnswers[it],
              auditMetadata = AuditMetadata(createdBy = context.ownerId, createdAt = Instant.now()))
        }
    val activeRound = rounds.last()
    configureActiveRound(activeRound, migrated.source, isOpen(context.group, live))
    rounds.forEach(entityManager::persist)
    migrated.content.activeRound = activeRound
    persistAnswers(answers, rounds)
    return activeRound
  }

  /**
   * v3 data can hold several answers of a user in a round, of which the latest is the one that
   * counted. Generated demo answers have the nil UUID as their creator.
   */
  private fun mapAnswers(
      migrated: MigratedContent,
      sources: List<AnswerV3>,
      mapper: QuestionnaireFormatMapper
  ): List<MigratedAnswer> {
    val answers = withoutDemos(migrated.source, sources).map { it to creatorId(it) }
    val latest =
        answers
            .groupBy { (answer, creatorId) -> roundNo(answer.round) to creatorId }
            .values
            .map { duplicates -> duplicates.maxBy { it.first.creationTimestamp ?: Instant.EPOCH } }
    (answers - latest.toSet()).forEach { (answer, _) ->
      logger.warn(
          "Answer {} dropped: the same user answered round {} later.", answer.id, answer.round)
    }
    return latest.mapNotNull { (source, creatorId) ->
      mapper.mapAnswer(source, migrated.source, migrated.mapped)?.let {
        MigratedAnswer(source, it, creatorId)
      }
    }
  }

  private fun persistAnswers(answers: List<MigratedAnswer>, rounds: List<Round>) {
    answers.chunked(JDBC_BATCH_SIZE).forEach { chunk ->
      val entities = chunk.map { newAnswer(it, rounds[roundNo(it.source.round) - 1]) }
      entities.forEach(entityManager::persist)
      entityManager.flush()
      entities.forEach(entityManager::detach)
    }
  }

  private fun newAnswer(answer: MigratedAnswer, round: Round) =
      Answer(
          id = UuidHelper.generateUuidV7(answerTimestamp(answer.source), randomGenerator),
          round = round,
          result = answer.mapped.result,
          formatData = answer.mapped.formatData,
          points = answer.mapped.points,
          durationMs = answer.mapped.durationMs,
          hidden = answer.mapped.hidden,
          auditMetadata = AuditMetadataUuidV7(createdBy = answer.creatorId))

  private fun withoutDemos(content: ContentV3, answers: List<AnswerV3>): List<AnswerV3> {
    val kept = answers.filter { UuidHelper.stringToUuid(it.creatorId) != UuidHelper.NIL }
    if (kept.size < answers.size) {
      logger.warn("{} demo answers to content {} dropped.", answers.size - kept.size, content.id)
    }
    return kept
  }

  /**
   * The answers of each content in view order, demo answers included, with one request for all
   * contents and further ones only for the contents with more answers than one page holds.
   */
  private fun findAnswersByContentIds(contentIds: List<String>): Map<String, List<JsonNode>> {
    val answers = contentIds.associateWith { mutableListOf<JsonNode>() }
    var pages = contentIds.map { AnswerPage(it, listOf(it), null) }
    while (pages.isNotEmpty()) {
      val results =
          couchdbMigrator.couchdbClient
              .post()
              .uri { it.path("/_design/Answer/_view/by_contentid_creatorid_round/queries").build() }
              .body(mapOf("queries" to pages.map { it.query() }))
              .retrieve()
              .body(CouchdbQueriesResponse::class.java)
              ?.results ?: throw RestClientException("Empty response to the answer queries")
      pages =
          pages.zip(results).mapNotNull { (page, result) ->
            val rows = result.rows
            answers.getValue(page.contentId).addAll(rows.take(COUCHDB_RESULT_LIMIT).map { it.doc })
            rows.getOrNull(COUCHDB_RESULT_LIMIT)?.let { next ->
              AnswerPage(page.contentId, next.key!!, next.id)
            }
          }
    }
    return answers
  }

  /** An answer without a creator is kept as the only answer of a tombstone user of its own. */
  private fun creatorId(answer: AnswerV3): UUID =
      UuidHelper.stringToUuid(answer.creatorId)
          ?: UUID.nameUUIDFromBytes("v3-answer-creator:${answer.id}".toByteArray()).also {
            logger.debug("Answer {} has no creator.", answer.id)
          }

  /**
   * [writtenContentIds] holds the IDs of the contents this step has written, which are the only
   * series contents in the table: the step runs only while there are no series, and template
   * contents come from other documents, whose IDs never equal a content's.
   */
  private data class GroupContext(
      val group: ContentGroupV3,
      val ownerId: UUID,
      val mapper: QuestionnaireFormatMapper,
      val writtenContentIds: Set<UUID>,
  )

  /** A series as the prefetch sees it: its ID and the distinct IDs of its contents. */
  private data class SeriesRef(val id: String, val contentIds: List<String>) {
    companion object {
      /**
       * Read from the unconverted document on the migrating thread, before its conversion strips
       * NUL from it, so that no node is shared with the prefetch threads. A series whose conversion
       * yields other IDs is fetched when it is taken.
       */
      fun of(doc: JsonNode) =
          SeriesRef(
              doc.path("_id").asString(),
              doc.path("contentIds")
                  .values()
                  .filter { it.isString }
                  .map { it.stringValue() }
                  .distinct())
    }
  }

  /** The CouchDB documents of a series: its contents and their answers by content ID. */
  private data class SeriesDocuments(
      val contents: List<JsonNode>,
      val answers: Map<String, List<JsonNode>>,
  )

  private data class MigratedContent(
      val source: ContentV3,
      val mapped: MappedContent,
      val content: Content,
  )

  private data class MigratedAnswer(
      val source: AnswerV3,
      val mapped: MappedAnswer,
      val creatorId: UUID,
  )

  /** A page of the answers of a content, which starts at [startKey] and [startDocId]. */
  private data class AnswerPage(val contentId: String, val startKey: Any, val startDocId: String?) {
    fun query(): Map<String, Any> = buildMap {
      put("startkey", startKey)
      startDocId?.let { put("startkey_docid", it) }
      put("endkey", listOf(contentId, mapOf<String, Any>()))
      put("include_docs", true)
      put("limit", COUCHDB_RESULT_LIMIT + 1)
    }
  }

  companion object {
    /** The series whose CouchDB documents are fetched ahead, and so the parallel requests. */
    private const val PREFETCH_SERIES = 4

    private fun contentId(contentId: String, groupId: String, existingIds: Set<UUID>): UUID {
      val id = UuidHelper.stringToUuid(contentId)!!
      return if (id in existingIds) UUID.nameUUIDFromBytes("$contentId:$groupId".toByteArray())
      else id
    }

    /**
     * v3 gives a content without a duration an end time far in the future while it is open, and
     * sets the end time to the moment answering is stopped by hand. Neither is a countdown, so only
     * a content with a duration keeps its end time, and only its passing counts as expiry.
     */
    private fun configureActiveRound(round: Round, source: ContentV3, open: Boolean) {
      val endTime = source.state?.answeringEndTime?.takeIf { source.duration > 0 }
      round.closed = !open
      round.answeringEndTime = endTime
      if (endTime != null && endTime.isBefore(Instant.now())) round.answeringExpiredAt = endTime
      if (open && round.answeringStartedAt == null) {
        round.answeringStartedAt =
            source.updateTimestamp ?: source.creationTimestamp ?: Instant.now()
      }
    }

    /** Outside LIVE publishing, v4 keeps every content's round open. */
    private fun isOpen(group: ContentGroupV3, live: Boolean): Boolean =
        publishingMode(group) != QuestionnairePublishingMode.LIVE || live

    private fun answerTimestamp(answer: AnswerV3): Instant =
        answer.creationTimestamp ?: answer.updateTimestamp ?: Instant.EPOCH

    /** A missing user's tombstone is created at the user's first answer in the series. */
    private fun firstAnswerAt(answers: List<MigratedAnswer>): Map<UUID, Instant> =
        answers
            .groupBy { it.creatorId }
            .mapValues { (_, it) -> it.minOf { answer -> answerTimestamp(answer.source) } }

    /**
     * The last released content: the one at the publishing index, or the nearest before it which
     * was migrated. v4 always releases at least the first content.
     */
    private fun publishedUpToContent(
        group: ContentGroupV3,
        contents: List<MigratedContent>
    ): Content? {
      if (publishingMode(group) == QuestionnairePublishingMode.ALL || contents.isEmpty())
          return null
      val releasedIds = group.contentIds.take(group.publishingIndex + 1).toSet()
      return (contents.lastOrNull { it.source.id in releasedIds } ?: contents.first()).content
    }

    /**
     * The content open for answering: the first one whose end time lies ahead, as a presenter may
     * have gone back to an earlier content, or else the one at the publishing index if it was never
     * started. A past end time means it was stopped or has expired.
     */
    private fun liveContentId(group: ContentGroupV3, contents: List<MigratedContent>): String? {
      if (publishingMode(group) != QuestionnairePublishingMode.LIVE) return null
      val now = Instant.now()
      val atIndex = group.contentIds.getOrNull(group.publishingIndex)
      val live =
          contents.firstOrNull { it.source.state?.answeringEndTime?.isAfter(now) == true }
              ?: contents.find {
                it.source.id == atIndex && it.source.state?.answeringEndTime == null
              }
      return live?.source?.id
    }

    /** v3 numbers the rounds of text contents and of some old contents from 0. */
    private fun roundNo(round: Int?): Int = (round ?: 1).coerceAtLeast(1)

    private fun publishingMode(group: ContentGroupV3): QuestionnairePublishingMode =
        QuestionnairePublishingMode.entries.find { it.name == group.publishingMode }
            ?: QuestionnairePublishingMode.ALL
  }
}
