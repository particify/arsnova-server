/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import jakarta.persistence.EntityManager
import jakarta.persistence.PersistenceContext
import java.time.Instant
import java.util.UUID
import net.particify.arsnova.core4.common.AuditMetadata
import net.particify.arsnova.core4.license.License
import net.particify.arsnova.core4.questionnaire.content.TemplateCredit
import net.particify.arsnova.core4.questionnaire.questionnaire.Questionnaire
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnairePublishingMode
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnaireType
import net.particify.arsnova.core4.questionnaire.round.Round
import net.particify.arsnova.core4.questionnaire.template.Template
import net.particify.arsnova.core4.questionnaire.template.TemplateRepository
import net.particify.arsnova.core4.questionnaire.template.TemplateTag
import net.particify.arsnova.core4.questionnaire.template.TemplateTagRepository
import net.particify.arsnova.core4.system.migration.v3.Content as ContentV3
import net.particify.arsnova.core4.system.migration.v3.ContentGroupTemplate as ContentGroupTemplateV3
import net.particify.arsnova.core4.system.migration.v3.TemplateTag as TemplateTagV3
import net.particify.arsnova.core4.user.internal.UserServiceImpl
import org.slf4j.LoggerFactory
import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional

/** A template's contents live in a room-less questionnaire which shares the template's ID. */
@Component
@ConditionalOnBooleanProperty(name = ["persistence.v3-migration.enabled"])
class TemplateMigrator(
    @PersistenceContext private val entityManager: EntityManager,
    private val couchdbMigrator: CouchdbMigrator,
    private val tombstoneUsers: TombstoneUsers,
    private val userService: UserServiceImpl,
    private val templateRepository: TemplateRepository,
    private val templateTagRepository: TemplateTagRepository,
) {
  private val logger = LoggerFactory.getLogger(this::class.java)

  @Transactional
  fun migrate() {
    logger.info("Migrating ContentGroupTemplate data...")
    val count = templateRepository.count()
    if (count > 0) {
      logger.warn("Template table not empty ({}), skipping migration.", count)
      return
    }
    val context = TemplateContext(QuestionnaireFormatMapper(), migrateTags())
    couchdbMigrator.migrate<ContentGroupTemplateV3> {
      migrateTemplate(it, context)
      null
    }
    context.mapper.logDroppedTextSummary()
  }

  /**
   * Returns the v4 tag ID for each v3 tag ID, which differ for a merged tag. Only IDs are kept, as
   * the persistence context is cleared between chunks.
   */
  private fun migrateTags(): Map<String, UUID> {
    val ids = mutableMapOf<String, UUID>()
    couchdbMigrator.migrate<TemplateTagV3> {
      ids[it.id] = migrateTag(it)
      null
    }
    return ids
  }

  private fun migrateTag(tag: TemplateTagV3): UUID {
    val id = UuidHelper.stringToUuid(tag.id)!!
    val name = tag.name.trim().take(TemplateTag.MAX_NAME_LENGTH)
    val existing = templateTagRepository.findByLanguageAndNameIgnoreCase(tag.language, name)
    if (existing != null) {
      logger.debug("Tag {} merged into tag {}.", tag.id, existing.id)
      return existing.id!!
    }
    entityManager.persist(
        TemplateTag(id = id, language = tag.language, name = name, verified = tag.verified))
    return id
  }

  private fun migrateTemplate(template: ContentGroupTemplateV3, context: TemplateContext) {
    val id = UuidHelper.stringToUuid(template.id)!!
    val published = isPublishable(template)
    val creatorId = resolveCreator(template, published) ?: return
    val createdAt = template.creationTimestamp ?: Instant.now()
    val auditMetadata =
        AuditMetadata(
            createdBy = creatorId, createdAt = createdAt, updatedAt = template.updateTimestamp)
    val name = context.mapper.truncateName(template.id, template.name)
    val questionnaire = newQuestionnaire(id, name, template.groupType, auditMetadata)
    val contents = couchdbMigrator.fetchByIds<ContentV3>(template.templateIds)
    val attributions = templateAttributions(contents)
    contents.forEach { addContent(questionnaire, it, auditMetadata, context, attributions) }
    entityManager.persist(questionnaire)
    // The template's foreign key to its questionnaire is no JPA association, so Hibernate does not
    // order the inserts by it.
    entityManager.flush()
    questionnaire.contents.forEach {
      val round = Round.initial(it, false)
      round.auditMetadata = auditMetadata.copy()
      entityManager.persist(round)
      it.activeRound = round
    }
    val newTemplate = newTemplate(id, name, template, auditMetadata, context)
    newTemplate.published = published
    entityManager.persist(newTemplate)
  }

  /** v4 publishes no template without a license, so such a template is migrated unpublished. */
  private fun isPublishable(template: ContentGroupTemplateV3): Boolean {
    if (template.published && template.license == null) {
      logger.warn("Template {} unpublished: it has no license.", template.id)
      return false
    }
    return template.published
  }

  private fun newQuestionnaire(
      id: UUID,
      name: String,
      groupType: String?,
      auditMetadata: AuditMetadata,
  ): Questionnaire {
    val type = QuestionnaireFormatMapper.questionnaireType(groupType)
    return Questionnaire(
        id = id,
        name = name,
        type = type,
        publishingMode = QuestionnairePublishingMode.ALL,
        statisticsPublished = true,
        correctOptionsPublished = true,
        leaderboardEnabled = type == QuestionnaireType.QUIZ,
        auditMetadata = auditMetadata.copy())
  }

  private fun addContent(
      questionnaire: Questionnaire,
      contentTemplate: ContentV3,
      auditMetadata: AuditMetadata,
      context: TemplateContext,
      attributions: Map<UUID, TemplateCredit>,
  ) {
    val mapped = context.mapper.mapContent(contentTemplate) ?: return
    val content =
        mapped.toContent(
            UuidHelper.stringToUuid(contentTemplate.id)!!, questionnaire, auditMetadata.copy())
    content.formatData = content.formatData?.withoutRuntimeState()
    content.upstreamAttributions =
        listOfNotNull(
            UuidHelper.stringToUuid(contentTemplate.groupTemplateId)?.let { attributions[it] })
    questionnaire.contents.add(content)
  }

  private fun newTemplate(
      id: UUID,
      name: String,
      template: ContentGroupTemplateV3,
      auditMetadata: AuditMetadata,
      context: TemplateContext,
  ) =
      Template(
          id = id,
          name = name,
          description = template.description,
          language = template.language,
          license = template.license?.let { findOrAddLicense(it) },
          attribution = template.attribution,
          aiGenerated = template.aiGenerated,
          tags =
              template.tagIds
                  .mapNotNull { context.tagIds[it] }
                  .distinct()
                  .map { entityManager.getReference(TemplateTag::class.java, it) }
                  .toMutableSet(),
          auditMetadata = auditMetadata.copy())

  /**
   * A template which is [published] keeps a creator which no longer exists as a tombstone user.
   * Nobody can reach an unpublished one, so it is skipped.
   */
  private fun resolveCreator(template: ContentGroupTemplateV3, published: Boolean): UUID? {
    val creatorId = UuidHelper.stringToUuid(template.creatorId)
    // A tombstone user created for an earlier published template does not count as existing.
    if (creatorId == null || !published && !userService.existsById(creatorId)) {
      logger.warn("Template {} skipped: creator {} not found.", template.id, template.creatorId)
      return null
    }
    if (published) {
      tombstoneUsers.createMissing(
          mapOf(creatorId to (template.creationTimestamp ?: Instant.now())))
    }
    return creatorId
  }

  /** A license an operator configured for v3 but which the catalogue lacks is kept as retired. */
  private fun findOrAddLicense(id: String): License {
    entityManager.find(License::class.java, id)?.let {
      return it
    }
    val license = License(id = id, name = id, selectable = false)
    entityManager.persist(license)
    logger.debug("License {} added as not selectable.", id)
    return license
  }

  /** Read from CouchDB, so that a content still attributes a template which was skipped. */
  private fun templateAttributions(contents: List<ContentV3>): Map<UUID, TemplateCredit> =
      couchdbMigrator
          .fetchByIds<ContentGroupTemplateV3>(contents.mapNotNull { it.groupTemplateId }.distinct())
          .associate { UuidHelper.stringToUuid(it.id)!! to it.templateAttribution() }

  private data class TemplateContext(
      val mapper: QuestionnaireFormatMapper,
      val tagIds: Map<String, UUID>,
  )
}
