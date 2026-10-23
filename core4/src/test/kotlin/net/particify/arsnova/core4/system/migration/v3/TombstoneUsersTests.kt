/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import net.particify.arsnova.core4.user.internal.UserServiceImpl
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired

class TombstoneUsersTests : MigrationIntegrationTests() {
  @Autowired lateinit var userService: UserServiceImpl

  @Test
  fun shouldCreateDeletedUsersOnlyForMissingIds() {
    val existing = UUID.randomUUID()
    createUser(existing)
    val missing = UUID.randomUUID()
    val firstSeenAt = Instant.parse("2025-03-01T08:00:00Z")

    val created = inTransaction {
      tombstoneUsers.createMissing(mapOf(existing to firstSeenAt, missing to firstSeenAt))
    }

    Assertions.assertEquals(1, created)
    val tombstone =
        jdbcClient
            .sql(
                """SELECT enabled, deleted, deleted_at, created_at FROM "user"."user" WHERE id = :id""")
            .param("id", missing)
            .query { rs, _ ->
              listOf(
                  rs.getBoolean("enabled"),
                  rs.getBoolean("deleted"),
                  rs.getObject("deleted_at", OffsetDateTime::class.java) != null,
                  rs.getObject("created_at", OffsetDateTime::class.java).toInstant())
            }
            .single()
    Assertions.assertEquals(listOf(false, true, true, firstSeenAt), tombstone)
    Assertions.assertFalse(userService.existsById(missing))
  }

  @Test
  fun shouldFindSoftDeletedUsersAndNotCreateThemAgain() {
    val missing = UUID.randomUUID()
    inTransaction { tombstoneUsers.createMissing(mapOf(missing to Instant.now())) }

    Assertions.assertEquals(
        setOf(missing),
        inTransaction { tombstoneUsers.findExisting(listOf(missing, UUID.randomUUID())) })
    Assertions.assertEquals(
        0, inTransaction { tombstoneUsers.createMissing(mapOf(missing to Instant.now())) })
  }
}
