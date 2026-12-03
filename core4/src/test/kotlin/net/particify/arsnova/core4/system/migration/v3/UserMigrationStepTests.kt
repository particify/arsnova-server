/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import java.util.UUID
import net.particify.arsnova.core4.system.migration.v3.MigrationFixtures.id
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import tools.jackson.module.kotlin.readValue

class UserMigrationStepTests : MigrationStepTests() {
  private fun user(number: Int) = row(""""user"."user"""", uuid(id('b', number)))

  private fun roles(userId: UUID): List<String> =
      jdbcClient
          .sql(
              """SELECT r.name FROM "user".user_role_mapping m """ +
                  """JOIN "user".role r ON r.id = m.role_id WHERE m.user_id = :id""")
          .param("id", userId)
          .query(String::class.java)
          .list()
          .filterNotNull()

  private fun externalLogins(userId: UUID): List<Pair<String, String>> =
      jdbcClient
          .sql(
              "SELECT provider_id::text, external_id FROM \"user\".external_login WHERE user_id = :id")
          .param("id", userId)
          .query { rs, _ -> rs.getString(1) to rs.getString(2) }
          .list()

  @Test
  fun shouldMigrateALocalAccountWithItsProfileAndRole() {
    val user = user(11)!!
    Assertions.assertEquals("ada@example.org", user["username"])
    Assertions.assertEquals(
        "{bcrypt}\$2a\$10\$abcdefghijklmnopqrstuuvwxyz0123456789ABCDEFGHIJKLMNOPQ",
        user["password"])
    Assertions.assertEquals("ada@example.org", user["mail_address"])
    Assertions.assertEquals("Ada", user["given_name"])
    Assertions.assertEquals("Lovelace", user["surname"])
    Assertions.assertEquals("2025-01-01T10:00:00Z", user["created_at"])
    Assertions.assertEquals("2025-06-01T10:00:00Z", user["last_activity_at"])
    Assertions.assertEquals("2025-05-01T10:00:00Z", user["announcements_read_at"])
    Assertions.assertEquals(
        mapOf(
            "contentAnswersDirectlyBelowChart" to true,
            "contentVisualizationUnitPercent" to true,
            "rotateWordcloudItems" to false,
            "showContentResultsDirectly" to true),
        MigrationFixtures.objectMapper.readValue<Map<String, Any>>(user["ui_settings"]!!))
    Assertions.assertEquals(listOf("USER"), roles(uuid(id('b', 11))))
  }

  @Test
  fun shouldMigrateAGuestWithoutUsernameOrMailAddress() {
    val user = user(12)!!
    Assertions.assertEquals(
        listOf(null, null, null, "false"),
        listOf("username", "mail_address", "unverified_mail_address", "deleted").map { user[it] })
  }

  /** The deletion columns are not insertable, so the cleared account is not marked deleted. */
  @Test
  fun shouldMigrateAnAnonymizedAccountClearedButNotMarkedDeleted() {
    val user = user(13)!!
    Assertions.assertEquals(
        listOf("false", null, null, null, null),
        listOf("deleted", "deleted_at", "given_name", "mail_address", "username").map { user[it] })
  }

  @Test
  fun shouldSkipAccountsOfUnsupportedOrUnmappedProviders() {
    Assertions.assertNull(user(14))
    Assertions.assertNull(user(15))
  }

  @Test
  fun shouldMigrateAnExternalAccountWithItsLoginAndSettledIdentity() {
    val user = user(16)!!
    Assertions.assertEquals(
        listOf(LDAP_PROVIDER_ID to "mixedcase"), externalLogins(uuid(id('b', 16))))
    Assertions.assertEquals("ldap@example.org", user["mail_address"])
    Assertions.assertNull(user["unverified_mail_address"])
    Assertions.assertEquals("mixedcase", user["username"])
    Assertions.assertNull(user["password"])
  }

  @Test
  fun shouldLeaveAMailAddressALocalAccountHoldsUnverifiedOnAnExternalAccount() {
    val user = user(17)!!
    Assertions.assertEquals(
        listOf(CAS_PROVIDER_ID to "cas-user"), externalLogins(uuid(id('b', 17))))
    Assertions.assertNull(user["mail_address"])
    Assertions.assertEquals("ada@example.org", user["unverified_mail_address"])
    Assertions.assertEquals("cas-user", user["username"])
  }
}
