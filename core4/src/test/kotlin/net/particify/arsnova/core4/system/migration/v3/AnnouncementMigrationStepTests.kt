/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import net.particify.arsnova.core4.system.migration.v3.MigrationFixtures.id
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test

class AnnouncementMigrationStepTests : MigrationStepTests() {
  private fun announcement(number: Int) = row("announcement.announcement", uuid(id('4', number)))

  @Test
  fun shouldMigrateAnAnnouncement() {
    val announcement = announcement(11)!!
    Assertions.assertEquals(
        listOf(
            uuid(id('a', 11)).toString(),
            "Welcome",
            "Hello",
            uuid(id('b', 11)).toString(),
            "2025-03-01T10:00:00Z"),
        listOf("room_id", "title", "body", "created_by", "created_at").map { announcement[it] })
  }

  @Test
  fun shouldSkipAnAnnouncementOfAMissingRoom() {
    Assertions.assertNull(announcement(12))
  }

  @Test
  fun shouldGiveAnAnnouncementOfAMissingCreatorToTheGhostUser() {
    Assertions.assertEquals(ghostUser.toString(), announcement(13)!!["created_by"])
  }

  @Test
  fun shouldTruncateAnOverlongTitleAndBody() {
    val announcement = announcement(14)!!
    Assertions.assertEquals("T".repeat(99), announcement["title"])
    Assertions.assertEquals("B".repeat(1999), announcement["body"])
  }
}
