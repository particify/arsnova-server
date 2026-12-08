/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.license

import liquibase.integration.spring.SpringLiquibase
import net.particify.arsnova.core4.TestcontainersConfiguration
import net.particify.arsnova.core4.questionnaire.executeAsCurrentUser
import net.particify.arsnova.core4.user.UserService
import net.particify.arsnova.core4.user.authenticationOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.graphql.ExecutionGraphQlService
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.context.ActiveProfiles

private const val LICENSE_ID = "CC-BY-NC-SA-4.0"

/** The licences are seeded once: operators may retire or reorder them for good. */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class LicenseSeedTests {
  @Autowired lateinit var graphQlService: ExecutionGraphQlService
  @Autowired lateinit var jdbcTemplate: JdbcTemplate
  @Autowired lateinit var licenseService: LicenseService
  @Autowired lateinit var liquibase: SpringLiquibase
  @Autowired lateinit var userService: UserService

  @AfterEach
  fun clearAuthentication() {
    SecurityContextHolder.clearContext()
  }

  private fun selectable(): Boolean =
      jdbcTemplate.queryForObject(
          "SELECT selectable FROM license.license WHERE id = ?", Boolean::class.java, LICENSE_ID)!!

  private fun setSelectable(selectable: Boolean) {
    jdbcTemplate.update(
        "UPDATE license.license SET selectable = ? WHERE id = ?", selectable, LICENSE_ID)
  }

  @Test
  fun shouldSeedEveryLicence() {
    val ids = setOf("CC0-1.0", "CC-BY-4.0", "CC-BY-SA-4.0", "CC-BY-NC-4.0", "CC-BY-NC-SA-4.0")
    Assertions.assertEquals(ids, licenseService.findAllById(ids).mapNotNull { it.id }.toSet())
  }

  /** Running the changelog again stands in for a restart. */
  @Test
  fun shouldKeepAnOperatorsChangeToASeededLicenceAcrossARestart() {
    setSelectable(false)
    try {
      liquibase.afterPropertiesSet()
      Assertions.assertFalse(selectable())
    } finally {
      setSelectable(true)
    }
  }

  @Test
  fun shouldRequireAttributionForEveryLicenceButCc0() {
    val user = userService.loadUserById(userService.createAccount().id!!)!!
    SecurityContextHolder.getContext().authentication = authenticationOf(user)
    val response =
        graphQlService.executeAsCurrentUser("{ templateLicenses { id attributionRequired } }")
    Assertions.assertTrue(response.errors.isEmpty(), response.errors.toString())
    Assertions.assertEquals(
        mapOf(
            "CC0-1.0" to false,
            "CC-BY-4.0" to true,
            "CC-BY-SA-4.0" to true,
            "CC-BY-NC-4.0" to true,
            "CC-BY-NC-SA-4.0" to true),
        response.field("templateLicenses").getValue<List<Map<String, Any>>>()!!.associate {
          it["id"] to it["attributionRequired"]
        })
  }
}
