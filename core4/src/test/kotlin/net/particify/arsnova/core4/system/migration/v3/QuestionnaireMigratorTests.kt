/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import net.particify.arsnova.core4.questionnaire.answer.LeaderboardServiceImpl
import net.particify.arsnova.core4.questionnaire.content.SortContentFormatData
import net.particify.arsnova.core4.system.migration.v3.MigrationFixtures.id
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.beans.factory.annotation.Autowired
import tools.jackson.module.kotlin.readValue

private const val ROUND_NUMBERS_SQL =
    "SELECT round_no::text FROM questionnaire.round WHERE content_id = :id ORDER BY round_no"

/** Keeps the IDs of the documents the tests generate apart from the fixtures. */
private const val GENERATED_ID_OFFSET = 1000

/** More answers to one content than two pages of the answer view hold. */
private const val PAGED_ANSWERS = COUCHDB_RESULT_LIMIT * 2 + 50

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class QuestionnaireMigratorTests : MigrationIntegrationTests() {
  @Autowired lateinit var couchdbStub: CouchdbStub
  @Autowired lateinit var leaderboardService: LeaderboardServiceImpl

  private val mixedSeries = uuid('c', 1)
  private val liveSeries = uuid('c', 2)
  private val upToSeries = uuid('c', 4)
  private val timedSeries = uuid('c', 5)
  private val revisitedSeries = uuid('c', 6)
  private val surveySeries = uuid('c', 7)
  private val creatorlessTombstone =
      UUID.nameUUIDFromBytes("v3-answer-creator:${id('9', 16)}".toByteArray())
  private val generatedContents = (1..3).map { id('d', GENERATED_ID_OFFSET + it) }
  private val sharedAnswerer = id('7', GENERATED_ID_OFFSET + 1)
  private val generatedAnswers =
      (1..PAGED_ANSWERS).map {
        generatedAnswer(GENERATED_ID_OFFSET + it, generatedContents[0], id('7', it), "2026-01-01")
      } +
          listOf(
              generatedAnswer(
                  2 * GENERATED_ID_OFFSET + 1, generatedContents[1], sharedAnswerer, "2026-01-03"),
              generatedAnswer(
                  2 * GENERATED_ID_OFFSET + 2, generatedContents[2], sharedAnswerer, "2026-01-02"))

  private val nulSeries = id('c', GENERATED_ID_OFFSET + 2)
  private val nulContents =
      listOf(
          mapOf(
              "_id" to id('d', GENERATED_ID_OFFSET + 4),
              "body" to "Choice",
              "format" to "CHOICE",
              "options" to listOf(mapOf("label" to "Ye\u0000s"), mapOf("label" to "No")),
              "state" to mapOf("round" to 1),
              "type" to "Content"),
          mapOf(
              "_id" to id('d', GENERATED_ID_OFFSET + 5),
              "body" to "Text",
              "format" to "TEXT",
              "state" to mapOf("round" to 1),
              "type" to "Content"))
  private val nulAnswer =
      mapOf(
          "_id" to id('9', 3 * GENERATED_ID_OFFSET + 1),
          "creationTimestamp" to "2026-01-01T10:00:00.000+00:00",
          "contentId" to id('d', GENERATED_ID_OFFSET + 5),
          "creatorId" to id('b', 2),
          "format" to "TEXT",
          "round" to 1,
          "body" to "Hel\u0000lo",
          "type" to "Answer")

  @BeforeAll
  fun migrate() {
    listOf(1, 2, 3).forEach { createUser(uuid('b', it)) }
    createRoom(uuid('a', 1), uuid('b', 1))
    createRoom(uuid('a', 5), uuid('b', 1))
    couchdbStub.addDocuments(
        "Content", generatedContents.map { generatedContent(it) } + nulContents)
    couchdbStub.addDocuments("Answer", generatedAnswers + nulAnswer)
    couchdbStub.addDocuments("ContentGroup", listOf(generatedSeries(), nulSeries()))
    try {
      createBean<QuestionnaireMigrator>().migrate()
    } finally {
      couchdbStub.removeDocuments(
          "Content", generatedContents + nulContents.map { it["_id"] as String })
      couchdbStub.removeDocuments(
          "Answer", (generatedAnswers + nulAnswer).map { it["_id"] as String })
      couchdbStub.removeDocuments(
          "ContentGroup", listOf(id('c', GENERATED_ID_OFFSET + 1), nulSeries))
    }
  }

  private fun copyId(contentNumber: Int, groupNumber: Int): UUID =
      UUID.nameUUIDFromBytes("${id('d', contentNumber)}:${id('c', groupNumber)}".toByteArray())

  private fun uuids(sql: String, id: UUID): List<UUID> =
      jdbcClient.sql(sql).param("id", id).query(UUID::class.java).list().filterNotNull()

  private fun strings(sql: String, id: UUID): List<String?> =
      jdbcClient.sql(sql).param("id", id).query(String::class.java).list()

  @Test
  fun shouldMigrateSeriesOfMigratedRoomsWithUniqueNames() {
    Assertions.assertEquals(
        listOf(
            "Live expired",
            "Live quiz",
            "Live stopped",
            "Live stopped empty",
            "Mixed series",
            "Mixed series (2)",
            "Revisited quiz",
            "Survey",
            "Timed quiz"),
        strings(
            "SELECT name FROM questionnaire.questionnaire WHERE room_id = :id ORDER BY name",
            uuid('a', 1)))
    Assertions.assertEquals(
        listOf<UUID>(),
        uuids("SELECT id FROM questionnaire.questionnaire WHERE id = :id", uuid('c', 3)))
  }

  @Test
  fun shouldKeepContentOrderAndSkipUnmappableContents() {
    Assertions.assertEquals(
        listOf(
            "CHOICE",
            "BINARY",
            "SCALE",
            "NUMERIC",
            "TEXT",
            "SORT",
            "PRIORITIZATION",
            "SHORT_ANSWER",
            "WORDCLOUD",
            "FLASHCARD",
            "SLIDE"),
        strings(
            "SELECT format_data->>'format' FROM questionnaire.content " +
                "WHERE questionnaire_id = :id ORDER BY position",
            mixedSeries))
  }

  @Test
  fun shouldCopySharedContentsWithTheirAnswers() {
    Assertions.assertEquals(
        listOf(copyId(2, 2), copyId(1, 2)),
        uuids(
            "SELECT id FROM questionnaire.content WHERE questionnaire_id = :id ORDER BY position",
            liveSeries))
    listOf(uuid('d', 1), copyId(1, 2)).forEach {
      Assertions.assertEquals(listOf("1", "2"), strings(ROUND_NUMBERS_SQL, it))
      Assertions.assertEquals(4, answersOf(it).size)
    }
  }

  @Test
  fun shouldKeepOnlyTheLatestAnswerPerUserAndRound() {
    val answers = answersOf(uuid('d', 1))
    Assertions.assertEquals(
        listOf(
                "1:${uuid('b', 2)}:[1]",
                "1:${uuid('b', 9)}:null",
                "1:$creatorlessTombstone:[2]",
                "2:${uuid('b', 2)}:[1]")
            .sorted(),
        answers.map { "${it.roundNo}:${it.createdBy}:${it.selection}" }.sorted())
    Assertions.assertEquals(
        Instant.parse("2026-01-01T11:00:00Z"), answers.single { it.roundNo == 2 }.createdAt)
  }

  @Test
  fun shouldCreateTombstonesForMissingCreators() {
    listOf(uuid('b', 9), creatorlessTombstone).forEach {
      Assertions.assertEquals(
          listOf("true"), strings("""SELECT deleted::text FROM "user"."user" WHERE id = :id""", it))
    }
  }

  @Test
  fun shouldMapRoundZeroToTheFirstRound() {
    Assertions.assertEquals(listOf("1"), strings(ROUND_NUMBERS_SQL, uuid('d', 6)))
    Assertions.assertEquals(
        listOf("false", "true"),
        strings(
            "SELECT a.hidden::text FROM questionnaire.answer a " +
                "JOIN questionnaire.round r ON r.id = a.round_id WHERE r.content_id = :id " +
                "ORDER BY a.hidden",
            uuid('d', 6)))
  }

  @Test
  fun shouldStoreRescaledPrioritization() {
    Assertions.assertEquals(
        listOf("[34, 33, 33]"),
        strings(
            "SELECT a.format_data->>'assignedPoints' FROM questionnaire.answer a " +
                "JOIN questionnaire.round r ON r.id = a.round_id WHERE r.content_id = :id",
            uuid('d', 8)))
  }

  @Test
  fun shouldOpenOnlyTheLiveContentOfALiveSeries() {
    val liveRound =
        uuids("SELECT active_round_id FROM questionnaire.content WHERE id = :id", copyId(1, 2))
    Assertions.assertEquals(
        liveRound,
        uuids("SELECT active_round_id FROM questionnaire.questionnaire WHERE id = :id", liveSeries))
    Assertions.assertEquals(listOf("false"), closedOfActiveRound(copyId(1, 2)))
    Assertions.assertEquals(listOf("true"), closedOfActiveRound(copyId(2, 2)))
    Assertions.assertEquals(
        listOf(copyId(1, 2)),
        uuids(
            "SELECT published_up_to_content_id FROM questionnaire.questionnaire WHERE id = :id",
            liveSeries))
  }

  @Test
  fun shouldKeepOnlyCountdownsAsAnsweringEndTimes() {
    val pastEnd = Instant.parse("2026-01-02T10:00:00Z")
    val stoppedByHand = ActiveRoundRow(null, null, true, null)
    // Started with its first answer.
    val untimedLive = ActiveRoundRow(null, null, false, Instant.parse("2026-01-01T10:16:00Z"))
    val expired = ActiveRoundRow(pastEnd, pastEnd, true, null)
    Assertions.assertEquals(
        listOf(stoppedByHand, untimedLive, expired),
        listOf(18, 19, 20).map { activeRoundOf(uuid('d', it)) })
  }

  @Test
  fun shouldNotReopenAStoppedOrExpiredContentAtThePublishingIndex() {
    val pastEnd = Instant.parse("2026-01-02T10:00:00Z")
    Assertions.assertEquals(
        listOf(
            ActiveRoundRow(null, null, true, Instant.parse("2026-01-02T09:30:00Z")),
            ActiveRoundRow(null, null, true, null),
            ActiveRoundRow(pastEnd, pastEnd, true, null)),
        listOf(25, 26, 27).map { activeRoundOf(uuid('d', it)) })
    listOf(8, 9, 10).forEach {
      Assertions.assertEquals(
          listOf<UUID>(),
          uuids(
              "SELECT active_round_id FROM questionnaire.questionnaire " +
                  "WHERE id = :id AND active_round_id IS NOT NULL",
              uuid('c', it)))
    }
    Assertions.assertEquals(listOf(uuid('b', 2)), answersOf(uuid('d', 25)).map { it.createdBy })
  }

  @Test
  fun shouldOpenTheContentWithARunningCountdownAfterThePresenterWentBack() {
    val liveRound =
        uuids("SELECT active_round_id FROM questionnaire.content WHERE id = :id", uuid('d', 21))
    Assertions.assertEquals(
        liveRound,
        uuids(
            "SELECT active_round_id FROM questionnaire.questionnaire WHERE id = :id",
            revisitedSeries))
    Assertions.assertEquals(
        ActiveRoundRow(
            Instant.parse("2999-01-01T00:00:00Z"),
            null,
            false,
            Instant.parse("2026-01-02T09:00:00Z")),
        activeRoundOf(uuid('d', 21)))
    Assertions.assertEquals(listOf("true"), closedOfActiveRound(uuid('d', 22)))
    Assertions.assertEquals(
        listOf(uuid('d', 22)),
        uuids(
            "SELECT published_up_to_content_id FROM questionnaire.questionnaire WHERE id = :id",
            revisitedSeries))
  }

  @Test
  fun shouldSkipDemoAnswers() {
    Assertions.assertEquals(listOf(uuid('b', 2)), answersOf(uuid('d', 19)).map { it.createdBy })
    Assertions.assertEquals(
        listOf("false"),
        strings(
            """SELECT (count(*) > 0)::text FROM "user"."user" WHERE id = :id""", UuidHelper.NIL))
    Assertions.assertEquals(
        listOf(uuid('b', 2)),
        leaderboardService.findLeaderboardByQuestionnaireId(timedSeries, null).map { it.userId })
  }

  @Test
  fun shouldEnableTheLeaderboardOfQuizzesOnly() {
    Assertions.assertEquals(
        listOf("false", "true", "true", "false"),
        listOf(mixedSeries, liveSeries, timedSeries, surveySeries).flatMap {
          strings(
              "SELECT leaderboard_enabled::text FROM questionnaire.questionnaire WHERE id = :id",
              it)
        })
  }

  @Test
  fun shouldStoreSortOptionsShuffledAndRemapTheAnswers() {
    val formatData =
        MigrationFixtures.objectMapper.readValue<SortContentFormatData>(
            strings(
                    "SELECT format_data::text FROM questionnaire.content WHERE id = :id",
                    uuid('d', 7))
                .single()!!)
    Assertions.assertEquals(listOf("Z", "X", "Y"), formatData.correctlyOrderedOptions())
    Assertions.assertNotEquals(listOf("X", "Y", "Z"), formatData.options)
    Assertions.assertEquals(
        listOf(formatData.correctOrder.toString().replace(" ", "")),
        answersOf(uuid('d', 7)).map { it.selection?.replace(" ", "") })
  }

  @Test
  fun shouldRescalePrioritizationWhoseSumIsNotTheBudget() {
    Assertions.assertEquals(
        listOf("[50, 30, 20]"),
        strings(
            "SELECT a.format_data->>'assignedPoints' FROM questionnaire.answer a " +
                "JOIN questionnaire.round r ON r.id = a.round_id WHERE r.content_id = :id",
            uuid('d', 23)))
  }

  @Test
  fun shouldSkipTheStepOnceSeriesExist() {
    val added = id('c', 99)
    couchdbStub.addDocuments(
        "ContentGroup",
        listOf(
            mapOf(
                "_id" to added,
                "roomId" to id('a', 1),
                "name" to "Late series",
                "type" to "ContentGroup")))
    try {
      createBean<QuestionnaireMigrator>().migrate()
    } finally {
      couchdbStub.removeDocuments("ContentGroup", listOf(added))
    }
    Assertions.assertEquals(
        listOf<UUID>(),
        uuids("SELECT id FROM questionnaire.questionnaire WHERE id = :id", uuid('c', 99)))
  }

  @Test
  fun shouldReleaseUpToTheNearestMigratedContent() {
    Assertions.assertEquals(
        listOf(uuid('d', 15)),
        uuids(
            "SELECT published_up_to_content_id FROM questionnaire.questionnaire WHERE id = :id",
            upToSeries))
    Assertions.assertEquals(
        listOf<UUID>(),
        uuids(
            "SELECT published_up_to_content_id FROM questionnaire.questionnaire " +
                "WHERE id = :id AND published_up_to_content_id IS NOT NULL",
            mixedSeries))
  }

  @Test
  fun shouldKeepTemplateProvenance() {
    Assertions.assertEquals(
        listOf(uuid('f', 1)),
        uuids(
            "SELECT source_template_id FROM questionnaire.questionnaire WHERE id = :id",
            mixedSeries))
    Assertions.assertEquals(
        listOf(uuid('f', 1).toString(), uuid('e', 1).toString(), "CC-BY-4.0", "Example"),
        jdbcClient
            .sql(
                "SELECT source_template_id::text, source_content_id::text, " +
                    "source_template_license_id, source_template_attribution " +
                    "FROM questionnaire.content WHERE id = :id")
            .param("id", uuid('d', 1))
            .query { rs, _ -> (1..4).map { rs.getString(it) } }
            .single())
  }

  @Test
  fun shouldAttributeASkippedSourceTemplate() {
    Assertions.assertEquals(
        listOf("CC-BY-SA-4.0"),
        strings(
            "SELECT source_template_license_id FROM questionnaire.content WHERE id = :id",
            uuid('d', 24)))
  }

  @Test
  fun shouldMigrateAllAnswersOfAContentBeyondOnePage() {
    val answers = answersOf(UuidHelper.stringToUuid(generatedContents[0])!!)
    Assertions.assertEquals(PAGED_ANSWERS, answers.size)
    Assertions.assertEquals(PAGED_ANSWERS, answers.map { it.createdBy }.distinct().size)
  }

  @Test
  fun shouldCreateTheTombstoneOfAUserAnsweringSeveralContentsAtTheFirstAnswer() {
    val userId = UuidHelper.stringToUuid(sharedAnswerer)!!
    Assertions.assertEquals(
        listOf(Instant.parse("2026-01-02T10:00:00Z")),
        jdbcClient
            .sql("""SELECT created_at FROM "user"."user" WHERE id = :id AND deleted""")
            .param("id", userId)
            .query { rs, _ -> rs.getObject("created_at", OffsetDateTime::class.java).toInstant() }
            .list())
    generatedContents.drop(1).forEach { contentId ->
      Assertions.assertEquals(
          listOf(userId), answersOf(UuidHelper.stringToUuid(contentId)!!).map { it.createdBy })
    }
  }

  @Test
  fun shouldRemoveNulCharacters() {
    Assertions.assertEquals(
        listOf("Nul series"),
        strings(
            "SELECT name FROM questionnaire.questionnaire WHERE id = :id",
            UuidHelper.stringToUuid(nulSeries)!!))
    Assertions.assertEquals(
        listOf("Yes"),
        strings(
            "SELECT format_data->'options'->>0 FROM questionnaire.content WHERE id = :id",
            uuid('d', GENERATED_ID_OFFSET + 4)))
    Assertions.assertEquals(
        listOf("Hello"),
        strings(
            "SELECT a.format_data->>'body' FROM questionnaire.answer a " +
                "JOIN questionnaire.round r ON r.id = a.round_id WHERE r.content_id = :id",
            uuid('d', GENERATED_ID_OFFSET + 5)))
  }

  private fun generatedContent(id: String) =
      mapOf(
          "_id" to id,
          "body" to "Content $id",
          "format" to "BINARY",
          "options" to listOf(mapOf("label" to "Yes"), mapOf("label" to "No")),
          "correctOptionIndexes" to listOf(0),
          "state" to mapOf("round" to 1),
          "type" to "Content")

  private fun generatedAnswer(number: Int, contentId: String, creatorId: String, day: String) =
      mapOf(
          "_id" to id('9', number),
          "creationTimestamp" to "${day}T10:00:00.000+00:00",
          "contentId" to contentId,
          "creatorId" to creatorId,
          "format" to "BINARY",
          "round" to 1,
          "selectedChoiceIndexes" to listOf(0),
          "type" to "Answer")

  private fun generatedSeries() =
      mapOf(
          "_id" to id('c', GENERATED_ID_OFFSET + 1),
          "roomId" to id('a', 5),
          "name" to "Generated series",
          "contentIds" to generatedContents,
          "published" to true,
          "type" to "ContentGroup")

  private fun nulSeries() =
      mapOf(
          "_id" to nulSeries,
          "roomId" to id('a', 5),
          "name" to "Nul\u0000 series",
          "contentIds" to nulContents.map { it["_id"] },
          "published" to true,
          "type" to "ContentGroup")

  private fun activeRoundOf(contentId: UUID): ActiveRoundRow =
      jdbcClient
          .sql(
              "SELECT r.answering_end_time, r.answering_expired_at, r.closed, " +
                  "r.answering_started_at FROM questionnaire.round r " +
                  "JOIN questionnaire.content c ON c.active_round_id = r.id WHERE c.id = :id")
          .param("id", contentId)
          .query { rs, _ ->
            ActiveRoundRow(
                rs.getObject("answering_end_time", OffsetDateTime::class.java)?.toInstant(),
                rs.getObject("answering_expired_at", OffsetDateTime::class.java)?.toInstant(),
                rs.getBoolean("closed"),
                rs.getObject("answering_started_at", OffsetDateTime::class.java)?.toInstant())
          }
          .single()

  private fun closedOfActiveRound(contentId: UUID) =
      strings(
          "SELECT r.closed::text FROM questionnaire.round r " +
              "JOIN questionnaire.content c ON c.active_round_id = r.id WHERE c.id = :id",
          contentId)

  private fun answersOf(contentId: UUID): List<MigratedAnswerRow> =
      jdbcClient
          .sql(
              "SELECT r.round_no, a.created_by, a.format_data->>'selectedChoiceIndexes' AS selection, " +
                  "uuid_extract_timestamp(a.id) AS created_at FROM questionnaire.answer a " +
                  "JOIN questionnaire.round r ON r.id = a.round_id WHERE r.content_id = :id")
          .param("id", contentId)
          .query { rs, _ ->
            MigratedAnswerRow(
                rs.getInt("round_no"),
                rs.getObject("created_by", UUID::class.java),
                rs.getString("selection"),
                rs.getObject("created_at", OffsetDateTime::class.java).toInstant())
          }
          .list()

  private data class ActiveRoundRow(
      val answeringEndTime: Instant?,
      val answeringExpiredAt: Instant?,
      val closed: Boolean,
      val answeringStartedAt: Instant?,
  )

  private data class MigratedAnswerRow(
      val roundNo: Int,
      val createdBy: UUID,
      val selection: String?,
      val createdAt: Instant,
  )
}
