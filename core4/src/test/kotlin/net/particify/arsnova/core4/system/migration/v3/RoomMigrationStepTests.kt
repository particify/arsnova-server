/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import java.time.Instant
import java.time.OffsetDateTime
import net.particify.arsnova.core4.system.migration.v3.MigrationFixtures.id
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.readValue

class RoomMigrationStepTests : MigrationStepTests() {
  private fun room(number: Int) = row("room.room", uuid(id('a', number)))!!

  private fun metadata(number: Int): Map<String, Any> =
      MigrationFixtures.objectMapper.readValue(room(number)["metadata"]!!)

  private fun memberships(number: Int): List<String> =
      jdbcClient
          .sql(
              "SELECT user_id, role, last_activity_at FROM room.membership " +
                  "WHERE room_id = :id ORDER BY user_id")
          .param("id", uuid(id('a', number)))
          .query { rs, _ ->
            "${rs.getString(1)} ${rs.getString(2)} " +
                rs.getObject(3, OffsetDateTime::class.java).toInstant()
          }
          .list()

  @Test
  fun shouldMigrateARoomWithItsOwnerAndTheMembershipsOfExistingUsers() {
    val room = room(11)
    Assertions.assertEquals(
        listOf(
            "11000011", "Lecture", "About", uuid(id('b', 11)).toString(), "2025-02-01T10:00:00Z"),
        listOf("short_id", "name", "description", "created_by", "created_at").map { room[it] })
    Assertions.assertEquals(
        listOf(
            "${uuid(id('b', 11))} OWNER 2025-07-01T10:00:00Z",
            "${uuid(id('b', 12))} PARTICIPANT 2025-07-02T10:00:00Z",
            "${uuid(id('b', 18))} EDITOR 2025-07-03T10:00:00Z"),
        memberships(11))
  }

  @Test
  fun shouldGiveARoomOfAMissingOwnerToTheGhostUserWithoutMemberships() {
    Assertions.assertEquals(ghostUser.toString(), room(12)["created_by"])
    Assertions.assertEquals(listOf<String>(), memberships(12))
  }

  @Test
  fun shouldMarkADuplicatedRoom() {
    Assertions.assertEquals(mapOf("duplicated" to true), metadata(13))
  }

  /** The original creation time is stored as epoch seconds. */
  @Test
  fun shouldDateAV2ImportByItsImportAndKeepTheOriginalCreationTime() {
    Assertions.assertEquals("2015-03-01T08:00:00Z", room(14)["created_at"])
    val metadata = metadata(14)
    Assertions.assertEquals("v2", metadata["importSource"])
    Assertions.assertEquals(
        Instant.parse("2025-02-05T10:00:00Z").epochSecond.toDouble(),
        (metadata["originallyCreatedAt"] as Number).toDouble())
  }

  @Test
  fun shouldTruncateAnOverlongNameAndDescription() {
    val room = room(15)
    Assertions.assertEquals("N".repeat(49), room["name"])
    Assertions.assertEquals("D".repeat(1999), room["description"])
  }

  @Test
  fun shouldDateARoomWithoutUsableCreationTimeByItsLastUpdate() {
    Assertions.assertEquals("2025-02-07T10:00:00Z", room(16)["created_at"])
    Assertions.assertEquals("2025-02-08T10:00:00Z", room(17)["created_at"])
  }
}
