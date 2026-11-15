/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import java.util.UUID
import net.particify.arsnova.core4.system.migration.v3.MigrationFixtures.id
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder
import org.springframework.boot.http.client.HttpClientSettings
import org.springframework.test.context.TestPropertySource
import org.springframework.web.client.RestClientException

/** Keeps the IDs of the documents the tests generate apart from the fixtures. */
private const val ID_OFFSET = 2000

private const val INVALID_ID = "' OR '1'='1"

/**
 * Runs with invalid documents skipped, in an application context of its own without the dev
 * fixtures, as the room and announcement steps only run on empty tables.
 */
@TestPropertySource(
    properties =
        [
            "persistence.v3-migration.skip-invalid-documents=true",
            "spring.liquibase.contexts=default",
        ])
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class InvalidDocumentSkipTests : MigrationIntegrationTests() {
  @Autowired lateinit var couchdbStub: CouchdbStub
  @Autowired lateinit var properties: MigrationProperties
  @Autowired lateinit var requestFactoryBuilder: ClientHttpRequestFactoryBuilder<*>
  @Autowired lateinit var httpClientSettings: HttpClientSettings

  private val owner = id('b', ID_OFFSET + 1)
  private val room = id('a', ID_OFFSET + 1)
  private val roomWithInvalidOwner = id('a', ID_OFFSET + 2)
  private val roomWithoutName = id('a', ID_OFFSET + 3)
  private val seriesWithInvalidAnswer = id('c', ID_OFFSET)
  private val invalidSeries = id('c', ID_OFFSET + 1)
  private val siblingSeries = id('c', ID_OFFSET + 2)
  private val seriesOfSkippedRoom = id('c', ID_OFFSET + 3)
  private val missingAnswerer = id('5', ID_OFFSET + 1)
  private val siblingAnswerer = id('5', ID_OFFSET + 2)
  private val missingTemplateCreator = id('5', ID_OFFSET + 3)
  private val invalidTemplate = id('f', ID_OFFSET + 1)

  private val rooms =
      listOf(
          room(room, "11110001", owner),
          room(roomWithInvalidOwner, "11110002", INVALID_ID),
          room(roomWithoutName, "11110003", owner) - "name")
  private val announcements =
      listOf(
          announcement(id('4', ID_OFFSET + 1), room),
          announcement(id('4', ID_OFFSET + 2), roomWithInvalidOwner))
  private val contents = (1..5).map { content(id('d', ID_OFFSET + it)) }
  private val answers =
      listOf(
          answer(1, contents[0], missingAnswerer),
          answer(2, contents[1], INVALID_ID),
          answer(3, contents[2], siblingAnswerer),
          answer(4, contents[3], siblingAnswerer),
          answer(5, contents[4], siblingAnswerer) + ("points" to "not-a-number"))
  private val series =
      listOf(
          series(seriesWithInvalidAnswer, room, listOf(contents[4])),
          series(invalidSeries, room, contents.take(2)),
          series(siblingSeries, room, listOf(contents[2])),
          series(seriesOfSkippedRoom, roomWithInvalidOwner, listOf(contents[3])))
  private val contentTemplateWithInvalidId = content("not-a-uuid") + ("type" to "ContentTemplate")
  private val template =
      mapOf(
          "_id" to invalidTemplate,
          "creationTimestamp" to "2026-01-01T10:00:00.000+00:00",
          "name" to "Template",
          "license" to "CC-BY-4.0",
          "published" to true,
          "creatorId" to missingTemplateCreator,
          "templateIds" to listOf(contentTemplateWithInvalidId.id()),
          "type" to "ContentGroupTemplate")

  private var failureWithoutSkipping: Throwable? = null
  private var failureOnEmptyResponse: Throwable? = null

  @BeforeAll
  fun migrate() {
    createUser(UuidHelper.stringToUuid(owner)!!)
    val documents =
        mapOf(
            "Room" to rooms,
            "Announcement" to announcements,
            "Content" to contents,
            "Answer" to answers,
            "ContentGroup" to series,
            "ContentTemplate" to listOf(contentTemplateWithInvalidId),
            "ContentGroupTemplate" to listOf(template))
    documents.forEach { (design, docs) -> couchdbStub.addDocuments(design, docs) }
    try {
      createBean<Migrator>().migrateRooms()
      createBean<Migrator>().migrateAnnouncements()
      createBean<TemplateMigrator>().migrate()
      failureOnEmptyResponse = migrateSeriesWithEmptyAllDocs()
      failureWithoutSkipping =
          runCatching { inTransaction { questionnaireMigratorWithoutSkipping().migrate() } }
              .exceptionOrNull()
      createBean<QuestionnaireMigrator>().migrate()
    } finally {
      documents.forEach { (design, docs) ->
        couchdbStub.removeDocuments(design, docs.map { it["_id"] as String })
      }
    }
  }

  @Test
  fun shouldFailTheStepWithoutSkipping() {
    Assertions.assertInstanceOf(IllegalArgumentException::class.java, failureWithoutSkipping)
  }

  @Test
  fun shouldFailTheStepOnAnEmptyResponseRatherThanSkip() {
    Assertions.assertInstanceOf(RestClientException::class.java, failureOnEmptyResponse)
  }

  @Test
  fun shouldSkipADocumentWhichDoesNotFitTheModelAndMigrateTheRestOfItsPage() {
    Assertions.assertEquals(listOf(uuid(room)), existing("room.room", room, roomWithoutName))
  }

  @Test
  fun shouldSkipARoomWithAnInvalidOwnerTogetherWithItsSeriesAndAnnouncements() {
    Assertions.assertEquals(listOf(uuid(room)), existing("room.room", room, roomWithInvalidOwner))
    Assertions.assertEquals(
        listOf(uuid(room)),
        jdbcClient
            .sql("SELECT room_id FROM announcement.announcement WHERE id IN (:ids)")
            .param("ids", announcements.map { uuid(it.id()) })
            .query(UUID::class.java)
            .list()
            .filterNotNull())
    Assertions.assertEquals(
        listOf<UUID>(), existing("questionnaire.questionnaire", seriesOfSkippedRoom))
  }

  @Test
  fun shouldLeaveNothingOfASkippedSeriesBehind() {
    Assertions.assertEquals(listOf<UUID>(), existing("questionnaire.questionnaire", invalidSeries))
    Assertions.assertEquals(
        listOf<UUID>(), existing("questionnaire.content", contents[0].id(), contents[1].id()))
    Assertions.assertEquals(0, rowsOfContents("questionnaire.round r", contents.take(2)))
    Assertions.assertEquals(listOf<UUID>(), existing(""""user"."user"""", missingAnswerer))
  }

  /** Its answers are fetched ahead, but converted while it is migrated. */
  @Test
  fun shouldSkipASeriesWithAnAnswerWhichDoesNotFitTheModel() {
    Assertions.assertEquals(
        listOf<UUID>(), existing("questionnaire.questionnaire", seriesWithInvalidAnswer))
    Assertions.assertEquals(listOf<UUID>(), existing("questionnaire.content", contents[4].id()))
    Assertions.assertEquals(0, rowsOfContents("questionnaire.round r", listOf(contents[4])))
  }

  @Test
  fun shouldMigrateTheSiblingOfASkippedSeriesCompletely() {
    Assertions.assertEquals(
        listOf(uuid(siblingSeries)), existing("questionnaire.questionnaire", siblingSeries))
    Assertions.assertEquals(
        listOf(uuid(contents[2].id())), existing("questionnaire.content", contents[2].id()))
    Assertions.assertEquals(1, rowsOfContents("questionnaire.round r", listOf(contents[2])))
    Assertions.assertEquals(
        1,
        rowsOfContents(
            "questionnaire.answer a JOIN questionnaire.round r ON r.id = a.round_id",
            listOf(contents[2])))
    Assertions.assertEquals(
        listOf(true),
        jdbcClient
            .sql("""SELECT deleted FROM "user"."user" WHERE id = :id""")
            .param("id", uuid(siblingAnswerer))
            .query(Boolean::class.javaObjectType)
            .list())
  }

  @Test
  fun shouldLeaveNoTombstoneOfASkippedTemplateBehind() {
    Assertions.assertEquals(listOf<UUID>(), existing("questionnaire.template", invalidTemplate))
    Assertions.assertEquals(listOf<UUID>(), existing(""""user"."user"""", missingTemplateCreator))
  }

  private fun migrateSeriesWithEmptyAllDocs(): Throwable? {
    couchdbStub.emptyAllDocs(true)
    try {
      return runCatching { createBean<QuestionnaireMigrator>().migrate() }.exceptionOrNull()
    } finally {
      couchdbStub.emptyAllDocs(false)
    }
  }

  private fun questionnaireMigratorWithoutSkipping() =
      QuestionnaireMigrator(
          entityManager,
          CouchdbMigrator(
              entityManager,
              properties.copy(skipInvalidDocuments = false),
              requestFactoryBuilder,
              httpClientSettings),
          tombstoneUsers)

  private fun uuid(id: String): UUID = UuidHelper.stringToUuid(id)!!

  private fun Map<String, Any?>.id() = this["_id"] as String

  private fun existing(table: String, vararg ids: String): List<UUID> =
      jdbcClient
          .sql("SELECT id FROM $table WHERE id IN (:ids) ORDER BY id")
          .param("ids", ids.map { uuid(it) })
          .query(UUID::class.java)
          .list()
          .filterNotNull()

  private fun rowsOfContents(from: String, contents: List<Map<String, Any?>>): Long =
      jdbcClient
          .sql("SELECT count(*) FROM $from WHERE r.content_id IN (:ids)")
          .param("ids", contents.map { uuid(it.id()) })
          .query(Long::class.javaObjectType)
          .single()

  private fun room(id: String, shortId: String, ownerId: String) =
      mapOf(
          "_id" to id,
          "creationTimestamp" to "2026-01-01T10:00:00.000+00:00",
          "shortId" to shortId,
          "name" to "Room $shortId",
          "ownerId" to ownerId,
          "type" to "Room")

  private fun announcement(id: String, roomId: String) =
      mapOf(
          "_id" to id,
          "creationTimestamp" to "2026-01-01T10:00:00.000+00:00",
          "roomId" to roomId,
          "title" to "Announcement",
          "body" to "Body",
          "creatorId" to owner,
          "type" to "Announcement")

  private fun content(id: String) =
      mapOf(
          "_id" to id,
          "body" to "Content $id",
          "format" to "BINARY",
          "options" to listOf(mapOf("label" to "Yes"), mapOf("label" to "No")),
          "state" to mapOf("round" to 1),
          "type" to "Content")

  private fun answer(number: Int, content: Map<String, Any?>, creatorId: String) =
      mapOf(
          "_id" to id('9', ID_OFFSET + number),
          "creationTimestamp" to "2026-01-01T10:00:00.000+00:00",
          "contentId" to content.id(),
          "creatorId" to creatorId,
          "format" to "BINARY",
          "round" to 1,
          "selectedChoiceIndexes" to listOf(0),
          "type" to "Answer")

  private fun series(id: String, roomId: String, contents: List<Map<String, Any?>>) =
      mapOf(
          "_id" to id,
          "roomId" to roomId,
          "name" to "Series $id",
          "contentIds" to contents.map { it.id() },
          "published" to true,
          "type" to "ContentGroup")
}
