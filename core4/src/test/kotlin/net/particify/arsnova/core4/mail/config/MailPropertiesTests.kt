/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.mail.config

import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource

class MailPropertiesTests {
  @Test
  fun shouldBindLowercaseTls() {
    Assertions.assertEquals(MailProperties.Tls.NONE, bind(mapOf("mail.tls" to "none")).tls)
  }

  @Test
  fun shouldBindImplicitTlsSetToFalse() {
    Assertions.assertEquals("false", bind(mapOf("mail.implicit-tls" to "false")).implicitTls)
  }

  private fun bind(properties: Map<String, String>): MailProperties =
      Binder(MapConfigurationPropertySource(properties))
          .bind("mail", MailProperties::class.java)
          .get()
}
