/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import java.time.Instant
import net.particify.arsnova.core4.system.migration.v3.MigrationFixtures.id
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestInstance
import org.springframework.beans.factory.annotation.Autowired

@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class MigratorRoomUserAliasTests : MigrationIntegrationTests() {
  @Autowired lateinit var couchdbStub: CouchdbStub

  @BeforeAll
  fun migrate() {
    listOf(1, 2, 3).forEach { createUser(uuid('b', it)) }
    createRoom(uuid('a', 2), uuid('b', 1))
    // The question series step leaves a tombstone for a deleted user whose answers it kept.
    inTransaction { tombstoneUsers.createMissing(mapOf(uuid('b', 9) to Instant.EPOCH)) }
    createBean<Migrator>().migrateRoomUserAliases()
  }

  private fun aliasesOfRoom(): List<String> =
      jdbcClient
          .sql(
              "SELECT user_id, alias, seed FROM room.user_alias WHERE room_id = :id ORDER BY user_id")
          .param("id", uuid('a', 2))
          .query { rs, _ -> "${rs.getString(1)}:${rs.getString(2)}:${rs.getInt(3)}" }
          .list()

  @Test
  fun shouldMigrateAliasesOfExistingRoomsAndUsersIncludingTombstones() {
    Assertions.assertEquals(
        listOf(
            "${uuid('b', 2)}:${"x".repeat(30)}:7",
            "${uuid('b', 3)}:null:3",
            "${uuid('b', 9)}:Gone:1"),
        aliasesOfRoom())
  }

  @Test
  fun shouldSkipTheStepOnceAliasesExist() {
    val added = id('6', 7)
    couchdbStub.addDocuments(
        "RoomUserAlias",
        listOf(
            mapOf(
                "_id" to added,
                "roomId" to id('a', 2),
                "userId" to id('b', 1),
                "seed" to 9,
                "type" to "RoomUserAlias")))
    try {
      createBean<Migrator>().migrateRoomUserAliases()
    } finally {
      couchdbStub.removeDocuments("RoomUserAlias", listOf(added))
    }
    Assertions.assertEquals(3, aliasesOfRoom().size)
  }
}
