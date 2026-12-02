/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.mail.config

import java.util.Properties
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource

class MailConfigurationTests {
  @ParameterizedTest
  @ValueSource(ints = [0, 25, 587])
  fun shouldRequireStartTlsByDefaultOffPort465(port: Int) {
    assertRequiresStartTls(mailProperties(MailProperties(port = port)))
  }

  @Test
  fun shouldUseImplicitTlsByDefaultOnPort465() {
    assertImplicitTls(mailProperties(MailProperties(port = 465)))
  }

  @Test
  fun shouldRequireStartTlsWhenSetOnPort465() {
    assertRequiresStartTls(
        mailProperties(MailProperties(port = 465, tls = MailProperties.Tls.STARTTLS)))
  }

  @Test
  fun shouldUseImplicitTlsWhenSetOnOtherPort() {
    assertImplicitTls(mailProperties(MailProperties(port = 587, tls = MailProperties.Tls.IMPLICIT)))
  }

  @ParameterizedTest
  @ValueSource(ints = [0, 465])
  fun shouldUsePlainSmtpWhenTlsIsNone(port: Int) {
    val properties = mailProperties(MailProperties(port = port, tls = MailProperties.Tls.NONE))
    Assertions.assertNull(properties.getProperty("mail.transport.protocol"))
    Assertions.assertNull(properties.getProperty("mail.smtp.starttls.enable"))
    Assertions.assertNull(properties.getProperty("mail.smtp.starttls.required"))
  }

  private fun mailProperties(mailProperties: MailProperties): Properties =
      MailConfiguration().mailSender(mailProperties).javaMailProperties

  private fun assertRequiresStartTls(properties: Properties) {
    Assertions.assertNull(properties.getProperty("mail.transport.protocol"))
    Assertions.assertEquals("true", properties.getProperty("mail.smtp.starttls.enable"))
    Assertions.assertEquals("true", properties.getProperty("mail.smtp.starttls.required"))
  }

  private fun assertImplicitTls(properties: Properties) {
    Assertions.assertEquals("smtps", properties.getProperty("mail.transport.protocol"))
    Assertions.assertNull(properties.getProperty("mail.smtp.starttls.enable"))
  }
}
