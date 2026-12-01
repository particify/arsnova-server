/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import java.util.UUID
import net.particify.arsnova.core4.system.migration.v3.MigrationFixtures.id
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.TestPropertySource
import org.springframework.web.client.RestClientException

/** Keeps the IDs of the documents the test generates apart from the fixtures. */
private const val GENERATED_ID_OFFSET = 1000

/** The documents migrated before the failing request, more than one progress interval. */
private const val DOCUMENTS_BEFORE_FAILURE = COUCHDB_PROGRESS_INTERVAL + COUCHDB_RESULT_LIMIT

/**
 * Needs a database without series, so it runs in an application context of its own, which the
 * otherwise unused property tells apart from the one the other migration tests share.
 */
@TestPropertySource(properties = ["migration-test.context=rollback"])
class QuestionnaireMigratorRollbackTests : MigrationIntegrationTests() {
  @Autowired lateinit var couchdbStub: CouchdbStub

  private val roomId = uuid('a', 3)

  /** The answers are fetched ahead of the series being migrated, on other threads. */
  @Test
  fun shouldRollBackFailedRunsCompletelyAndMigrateEverythingOnTheNextRun() {
    listOf(1, 2, 3).forEach { createUser(uuid('b', it)) }
    createRoom(uuid('a', 1), uuid('b', 1))
    createRoom(roomId, uuid('b', 1))
    createBean<TemplateMigrator>().migrate()
    Assertions.assertTrue(count("SELECT count(*) FROM questionnaire.questionnaire") > 0)
    val numbers = (1..DOCUMENTS_BEFORE_FAILURE + 1).map { GENERATED_ID_OFFSET + it }
    couchdbStub.addDocuments("Content", numbers.map { generatedContent(it) })
    couchdbStub.addDocuments("Answer", numbers.map { generatedAnswer(it) })
    couchdbStub.addDocuments("ContentGroup", numbers.map { generatedSeries(it) })
    try {
      listOf<() -> Unit>(
              {
                couchdbStub.failOnce(
                    "ContentGroup", couchdbStub.ids("ContentGroup")[DOCUMENTS_BEFORE_FAILURE])
              },
              { couchdbStub.failAnswersOnce(id('d', numbers[DOCUMENTS_BEFORE_FAILURE - 1])) })
          .forEach { injectFailure ->
            injectFailure()
            Assertions.assertThrows(RestClientException::class.java) {
              createBean<QuestionnaireMigrator>().migrate()
            }
            assertNothingMigrated(numbers)
          }

      createBean<QuestionnaireMigrator>().migrate()
      assertEverythingMigrated(numbers)
    } finally {
      couchdbStub.removeDocuments("Content", numbers.map { id('d', it) })
      couchdbStub.removeDocuments("Answer", numbers.map { id('9', it) })
      couchdbStub.removeDocuments("ContentGroup", numbers.map { id('c', it) })
    }
  }

  private fun assertNothingMigrated(numbers: List<Int>) {
    listOf(
            "SELECT count(*) FROM questionnaire.questionnaire WHERE room_id IS NOT NULL",
            "SELECT count(*) FROM questionnaire.content c JOIN questionnaire.questionnaire q " +
                "ON q.id = c.questionnaire_id WHERE q.room_id IS NOT NULL",
            "SELECT count(*) FROM questionnaire.round r JOIN questionnaire.content c " +
                "ON c.id = r.content_id JOIN questionnaire.questionnaire q " +
                "ON q.id = c.questionnaire_id WHERE q.room_id IS NOT NULL",
            "SELECT count(*) FROM questionnaire.answer")
        .forEach { Assertions.assertEquals(0, count(it), it) }
    Assertions.assertEquals(0, usersAmong(numbers))
  }

  private fun assertEverythingMigrated(numbers: List<Int>) {
    Assertions.assertEquals(
        numbers.size.toLong(),
        count("SELECT count(*) FROM questionnaire.questionnaire WHERE room_id = '$roomId'"))
    Assertions.assertEquals(
        numbers.size.toLong(),
        count(
            "SELECT count(*) FROM questionnaire.answer a JOIN questionnaire.round r " +
                "ON r.id = a.round_id JOIN questionnaire.content c ON c.id = r.content_id " +
                "JOIN questionnaire.questionnaire q ON q.id = c.questionnaire_id " +
                "WHERE q.room_id = '$roomId'"))
    Assertions.assertEquals(numbers.size.toLong(), usersAmong(numbers))
    Assertions.assertEquals(
        listOf(uuid('c', 1)),
        jdbcClient
            .sql("SELECT id FROM questionnaire.questionnaire WHERE id = :id")
            .param("id", uuid('c', 1))
            .query(UUID::class.java)
            .list())
  }

  private fun count(sql: String): Long =
      jdbcClient.sql(sql).query(Long::class.javaObjectType).single()

  private fun usersAmong(numbers: List<Int>): Long =
      jdbcClient
          .sql("""SELECT count(*) FROM "user"."user" WHERE id IN (:ids)""")
          .param("ids", numbers.map { uuid('5', it) })
          .query(Long::class.javaObjectType)
          .single()

  private fun generatedContent(number: Int) =
      mapOf(
          "_id" to id('d', number),
          "body" to "Content $number",
          "format" to "BINARY",
          "options" to listOf(mapOf("label" to "Yes"), mapOf("label" to "No")),
          "correctOptionIndexes" to listOf(0),
          "state" to mapOf("round" to 1),
          "type" to "Content")

  private fun generatedAnswer(number: Int) =
      mapOf(
          "_id" to id('9', number),
          "creationTimestamp" to "2026-01-01T10:00:00.000+00:00",
          "contentId" to id('d', number),
          "creatorId" to id('5', number),
          "format" to "BINARY",
          "round" to 1,
          "selectedChoiceIndexes" to listOf(0),
          "type" to "Answer")

  private fun generatedSeries(number: Int) =
      mapOf(
          "_id" to id('c', number),
          "roomId" to id('a', 3),
          "name" to "Series $number",
          "contentIds" to listOf(id('d', number)),
          "published" to true,
          "type" to "ContentGroup")
}
