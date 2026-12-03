/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.user.internal

import java.util.Locale
import net.particify.arsnova.core4.mail.MailService
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.springframework.boot.context.properties.source.InvalidConfigurationPropertyValueException

/** Local accounts cannot be verified or reset without mail, so they fail the start without it. */
class LocalAccountMailGuardTests {
  @Test
  fun shouldRejectLocalAccountsWithoutMail() {
    val exception =
        assertThrows<InvalidConfigurationPropertyValueException> {
          LocalAccountMailGuard(localAccount(enabled = true), mailService(isConfigured = false))
        }
    Assertions.assertEquals("security.local-account.enabled", exception.name)
  }

  @Test
  fun shouldAcceptLocalAccountsWithMail() {
    assertDoesNotThrow {
      LocalAccountMailGuard(localAccount(enabled = true), mailService(isConfigured = true))
    }
  }

  @Test
  fun shouldAcceptMissingMailWithoutLocalAccounts() {
    assertDoesNotThrow {
      LocalAccountMailGuard(localAccount(enabled = false), mailService(isConfigured = false))
    }
  }

  private fun localAccount(enabled: Boolean) =
      LocalAccountProperties(enabled = enabled, selfRegistrationEnabled = enabled)

  private fun mailService(isConfigured: Boolean) =
      object : MailService {
        override val configured = isConfigured

        override fun sendMail(
            address: String,
            template: String,
            locale: Locale,
            data: () -> Map<String, Any>
        ) {
          error("No mail is sent while the application starts")
        }
      }
}
