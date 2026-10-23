/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import java.util.UUID
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class TemplateMigratorTests : MigrationIntegrationTests() {
  @BeforeAll
  fun migrate() {
    createUser(uuid('b', 1))
    createBean<TemplateMigrator>().migrate()
  }

  private fun templateIds(vararg ids: UUID): List<UUID> =
      jdbcClient
          .sql("SELECT id FROM questionnaire.template WHERE id IN (:ids) ORDER BY id")
          .param("ids", ids.toList())
          .query(UUID::class.java)
          .list()
          .filterNotNull()

  @Test
  fun shouldMigratePublishedTemplatesAndSkipUnreachableOnes() {
    Assertions.assertEquals(
        listOf(uuid('f', 1), uuid('f', 2)),
        templateIds(uuid('f', 1), uuid('f', 2), uuid('f', 3), uuid('f', 5)))
    Assertions.assertEquals(
        listOf("CC-BY-4.0", "true", "de", "Example"),
        jdbcClient
            .sql(
                "SELECT license_id, published::text, language, attribution " +
                    "FROM questionnaire.template WHERE id = :id")
            .param("id", uuid('f', 1))
            .query { rs, _ -> (1..4).map { rs.getString(it) } }
            .single())
  }

  @Test
  fun shouldMigratePublishedTemplateWithoutLicenseUnpublished() {
    Assertions.assertEquals(
        listOf(false),
        jdbcClient
            .sql("SELECT published FROM questionnaire.template WHERE id = :id")
            .param("id", uuid('f', 4))
            .query(Boolean::class.java)
            .list())
  }

  @Test
  fun shouldEnableTheLeaderboardOfQuizzesOnly() {
    Assertions.assertEquals(
        listOf(false, true),
        jdbcClient
            .sql(
                "SELECT leaderboard_enabled FROM questionnaire.questionnaire " +
                    "WHERE id IN (:ids) ORDER BY id")
            .param("ids", listOf(uuid('f', 1), uuid('f', 4)))
            .query(Boolean::class.java)
            .list())
  }

  @Test
  fun shouldKeepContentsInARoomlessUnpublishedQuestionnaire() {
    val questionnaire =
        jdbcClient
            .sql("SELECT room_id, published FROM questionnaire.questionnaire WHERE id = :id")
            .param("id", uuid('f', 1))
            .query { rs, _ -> rs.getObject("room_id") to rs.getBoolean("published") }
            .single()
    Assertions.assertEquals(null to false, questionnaire)
    Assertions.assertEquals(
        listOf("CHOICE", "WORDCLOUD"),
        jdbcClient
            .sql(
                "SELECT format_data->>'format' FROM questionnaire.content " +
                    "WHERE questionnaire_id = :id AND active_round_id IS NOT NULL ORDER BY position")
            .param("id", uuid('f', 1))
            .query(String::class.java)
            .list())
  }

  @Test
  fun shouldDropRuntimeStateAndAttributeTheUpstreamTemplate() {
    Assertions.assertEquals(
        listOf("[]"),
        jdbcClient
            .sql("SELECT format_data->>'bannedKeywords' FROM questionnaire.content WHERE id = :id")
            .param("id", uuid('e', 2))
            .query(String::class.java)
            .list())
    Assertions.assertEquals(
        listOf(uuid('f', 2).toString(), "Custom-1.0"), upstreamAttributionOf(uuid('e', 2)))
  }

  @Test
  fun shouldAttributeASkippedUpstreamTemplate() {
    Assertions.assertEquals(
        listOf(uuid('f', 3).toString(), "CC-BY-SA-4.0"), upstreamAttributionOf(uuid('e', 5)))
  }

  private fun upstreamAttributionOf(contentId: UUID): List<String?> =
      jdbcClient
          .sql(
              "SELECT upstream_attributions->0->>'templateId', " +
                  "upstream_attributions->0->>'licenseId' FROM questionnaire.content WHERE id = :id")
          .param("id", contentId)
          .query { rs, _ -> (1..2).map { rs.getString(it) } }
          .single()

  @Test
  fun shouldAddUnknownLicenseAsNotSelectable() {
    Assertions.assertEquals(
        listOf(false),
        jdbcClient
            .sql("SELECT selectable FROM license.license WHERE id = 'Custom-1.0'")
            .query(Boolean::class.java)
            .list())
  }

  @Test
  fun shouldKeepMissingCreatorOfPublishedTemplateAsTombstone() {
    Assertions.assertEquals(
        listOf(uuid('b', 8)),
        jdbcClient
            .sql("SELECT created_by FROM questionnaire.template WHERE id = :id")
            .param("id", uuid('f', 2))
            .query(UUID::class.java)
            .list())
    Assertions.assertEquals(
        listOf(true),
        jdbcClient
            .sql("""SELECT deleted FROM "user"."user" WHERE id = :id""")
            .param("id", uuid('b', 8))
            .query(Boolean::class.java)
            .list())
  }

  @Test
  fun shouldMergeTagsOfTheSameName() {
    Assertions.assertEquals(
        listOf(uuid('8', 1)),
        jdbcClient
            .sql("SELECT tag_id FROM questionnaire.template_tag_mapping WHERE template_id = :id")
            .param("id", uuid('f', 1))
            .query(UUID::class.java)
            .list())
    Assertions.assertEquals(
        listOf(uuid('8', 1), uuid('8', 3)),
        jdbcClient
            .sql("SELECT id FROM questionnaire.template_tag WHERE id IN (:ids) ORDER BY id")
            .param("ids", listOf(uuid('8', 1), uuid('8', 2), uuid('8', 3)))
            .query(UUID::class.java)
            .list())
  }

  /** Migrating the fixtures again would collide with the templates they already became. */
  @Test
  fun shouldSkipTheStepOnceTemplatesExist() {
    val countSql = "SELECT count(*) FROM questionnaire.template"
    val before = jdbcClient.sql(countSql).query(Long::class.javaObjectType).single()
    createBean<TemplateMigrator>().migrate()
    Assertions.assertEquals(
        before, jdbcClient.sql(countSql).query(Long::class.javaObjectType).single())
  }
}
