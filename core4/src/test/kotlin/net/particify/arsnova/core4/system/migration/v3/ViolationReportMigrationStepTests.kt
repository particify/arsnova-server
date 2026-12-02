/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import net.particify.arsnova.core4.system.migration.v3.MigrationFixtures.id
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test

class ViolationReportMigrationStepTests : MigrationStepTests() {
  private fun reports(): List<List<String?>> =
      jdbcClient
          .sql(
              "SELECT target_type, target_id, reason, decision, description, created_by " +
                  "FROM violation_report.violation_report ORDER BY description")
          .query { rs, _ -> (1..6).map { rs.getString(it) } }
          .list()

  @Test
  fun shouldMigrateReportsOfKnownTargetTypesWithAGhostUserForAMissingCreator() {
    Assertions.assertEquals(
        listOf(
            listOf(
                "TEMPLATE",
                uuid(id('f', 1)).toString(),
                "COPYRIGHT",
                "REMOVAL",
                "Copied",
                ghostUser.toString()),
            listOf(
                "ROOM",
                uuid(id('a', 11)).toString(),
                "ADVERTISING",
                "INVALID",
                "Spam",
                uuid(id('b', 11)).toString())),
        reports())
  }
}
