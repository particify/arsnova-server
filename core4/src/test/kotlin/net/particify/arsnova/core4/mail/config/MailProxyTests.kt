/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.mail.config

import net.particify.arsnova.core4.common.ConnectTestProxy
import net.particify.arsnova.core4.common.tunnelProxyProperties
import net.particify.arsnova.core4.common.withSystemProperties
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.mail.SimpleMailMessage
import org.springframework.mail.javamail.JavaMailSender

/** Does not resolve, so a mail for it arrives only through the proxy. */
private const val UNRESOLVABLE_HOST = "smtp.invalid"
private const val SUBJECT = "Proxy test"

/**
 * The proxy decision is taken when the sender is built, so the proxy properties are only set
 * meanwhile.
 */
class MailProxyTests {
  private val smtpServer = SmtpTestServer()
  private val proxy = ConnectTestProxy(smtpServer.port)

  @AfterEach
  fun stopServers() {
    proxy.stop()
    smtpServer.stop()
  }

  @Test
  fun shouldSendThroughProxyFromSystemProperties() {
    val mailSender =
        withSystemProperties(tunnelProxyProperties(proxy.port)) { mailSender(UNRESOLVABLE_HOST) }
    send(mailSender)
    Assertions.assertEquals(
        listOf("$UNRESOLVABLE_HOST:${smtpServer.port}"), proxy.connectAuthorities)
    assertMailArrived()
  }

  @Test
  fun shouldSendDirectlyWithoutProxyProperties() {
    send(mailSender("localhost"))
    assertMailArrived()
  }

  @Test
  fun shouldSendDirectlyToHostExcludedFromProxy() {
    val properties = tunnelProxyProperties(proxy.port) + ("http.nonProxyHosts" to "localhost")
    val mailSender = withSystemProperties(properties) { mailSender("localhost") }
    send(mailSender)
    Assertions.assertEquals(listOf<String>(), proxy.connectAuthorities)
    assertMailArrived()
  }

  private fun mailSender(host: String) =
      MailConfiguration()
          .mailSender(
              MailProperties(
                  senderAddress = "sender@example.com",
                  senderName = "Sender",
                  host = host,
                  port = smtpServer.port,
                  tls = MailProperties.Tls.NONE))

  private fun send(mailSender: JavaMailSender) {
    val message = SimpleMailMessage()
    message.from = "sender@example.com"
    message.setTo("recipient@example.com")
    message.subject = SUBJECT
    message.text = "Text"
    mailSender.send(message)
  }

  private fun assertMailArrived() {
    Assertions.assertEquals(1, smtpServer.messages.size)
    Assertions.assertTrue(smtpServer.messages.single().contains("Subject: $SUBJECT"))
  }
}
