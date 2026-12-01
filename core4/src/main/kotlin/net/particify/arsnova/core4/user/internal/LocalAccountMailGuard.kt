/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.user.internal

import net.particify.arsnova.core4.mail.MailService
import org.springframework.boot.context.properties.source.InvalidConfigurationPropertyValueException
import org.springframework.stereotype.Component

/**
 * Local accounts depend on mail for their verification and password reset, so an installation
 * offering them without a mail server would accept registrations it can never complete.
 */
@Component
class LocalAccountMailGuard(properties: LocalAccountProperties, mailService: MailService) {
  init {
    if (properties.enabled && !mailService.configured) {
      throw InvalidConfigurationPropertyValueException(
          "security.local-account.enabled",
          true,
          "Local accounts require mail. " +
              "Set mail.host and mail.sender-address, or disable local accounts.")
    }
  }
}
