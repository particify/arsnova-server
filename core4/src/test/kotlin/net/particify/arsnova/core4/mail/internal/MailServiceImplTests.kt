/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.mail.internal

import jakarta.mail.Session
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import java.util.Locale
import java.util.Properties
import net.particify.arsnova.core4.common.ServiceProperties
import net.particify.arsnova.core4.common.exception.InvalidInputException
import net.particify.arsnova.core4.mail.MailAddressTemporarilyBlockedException
import net.particify.arsnova.core4.mail.config.MailProperties
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.junit.jupiter.api.assertThrows
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.ValueSource
import org.mockito.ArgumentCaptor
import org.mockito.Mockito
import org.springframework.boot.context.properties.source.InvalidConfigurationPropertyValueException
import org.springframework.mail.javamail.JavaMailSender
import org.thymeleaf.spring6.SpringTemplateEngine
import org.thymeleaf.templateresolver.StringTemplateResolver

private const val TEMPLATE = "template"

class MailServiceImplTests {
  private val mailSender = Mockito.mock(JavaMailSender::class.java)
  private val mailService =
      createMailService(
          MailProperties(
              senderAddress = "sender@example.com", senderName = "Sender", host = "localhost"))

  init {
    Mockito.`when`(mailSender.createMimeMessage()).thenAnswer {
      MimeMessage(Session.getInstance(Properties()))
    }
  }

  @Test
  fun shouldSendToBareAddress() {
    mailService.sendMail("recipient@example.com", TEMPLATE, mapOf(), Locale.ENGLISH)
    val message = ArgumentCaptor.forClass(MimeMessage::class.java)
    Mockito.verify(mailSender).send(message.capture())
    Assertions.assertArrayEquals(
        arrayOf(InternetAddress("recipient@example.com")), message.value.allRecipients)
  }

  /**
   * JavaMail accepts each of these as a recipient list, and would deliver to an address other than
   * the one passed in, or to more than one.
   */
  @ParameterizedTest
  @ValueSource(
      strings =
          [
              "'My Name' <name@example.com>",
              "<x@example.com> a@example.org",
              "a@example.org (comment)",
              "a@example.org, b@example.org",
              "mail@example.com>",
              " padded@example.com"])
  fun shouldRejectRecipientOtherThanBareAddress(address: String) {
    assertThrows<InvalidInputException> {
      mailService.sendMail(address, TEMPLATE, mapOf(), Locale.ENGLISH)
    }
    Mockito.verify(mailSender, Mockito.never()).send(Mockito.any(MimeMessage::class.java))
  }

  @Test
  fun shouldBlockRepeatedMailRegardlessOfCase() {
    mailService.sendMail("Repeated@Example.com", TEMPLATE, mapOf(), Locale.ENGLISH)
    assertThrows<MailAddressTemporarilyBlockedException> {
      mailService.sendMail("repeated@example.com", TEMPLATE, mapOf(), Locale.ENGLISH)
    }
  }

  @Test
  fun shouldNotSupplyDataForBlockedAddress() {
    mailService.sendMail("supplied@example.com", TEMPLATE, mapOf(), Locale.ENGLISH)
    var supplied = false
    assertThrows<MailAddressTemporarilyBlockedException> {
      mailService.sendMail("supplied@example.com", TEMPLATE, Locale.ENGLISH) {
        supplied = true
        mapOf()
      }
    }
    Assertions.assertFalse(supplied)
  }

  @Test
  fun shouldNotSendIfDataCannotBeSupplied() {
    assertThrows<IllegalStateException> {
      mailService.sendMail("unsupplied@example.com", TEMPLATE, Locale.ENGLISH) { error("No data") }
    }
    Mockito.verify(mailSender, Mockito.never()).send(Mockito.any(MimeMessage::class.java))
  }

  @Test
  fun shouldSendFromBareAddressWithoutSenderName() {
    createMailService(MailProperties(senderAddress = "sender@example.com", host = "localhost"))
        .sendMail("recipient@example.com", TEMPLATE, mapOf(), Locale.ENGLISH)
    val message = ArgumentCaptor.forClass(MimeMessage::class.java)
    Mockito.verify(mailSender).send(message.capture())
    Assertions.assertArrayEquals(arrayOf(InternetAddress("sender@example.com")), message.value.from)
  }

  @Test
  fun shouldAcceptNoMailSettings() {
    assertDoesNotThrow { createMailService(MailProperties()) }
  }

  @Test
  fun shouldRejectHostWithoutSenderAddress() {
    val exception =
        assertThrows<InvalidConfigurationPropertyValueException> {
          createMailService(MailProperties(host = "localhost"))
        }
    Assertions.assertEquals("mail.host", exception.name)
  }

  @Test
  fun shouldRejectSenderAddressWithoutHost() {
    val exception =
        assertThrows<InvalidConfigurationPropertyValueException> {
          createMailService(MailProperties(senderAddress = "sender@example.com"))
        }
    Assertions.assertEquals("mail.sender-address", exception.name)
  }

  @Test
  fun shouldRejectImplicitTls() {
    val exception =
        assertThrows<InvalidConfigurationPropertyValueException> {
          createMailService(
              MailProperties(
                  senderAddress = "sender@example.com", host = "localhost", implicitTls = "true"))
        }
    Assertions.assertEquals("mail.implicit-tls", exception.name)
  }

  private fun createMailService(mailProperties: MailProperties) =
      MailServiceImpl(
          mailSender,
          mailProperties,
          ServiceProperties(productName = "Product", rootUrl = "https://example.com"),
          templateEngine(),
          templateEngine())

  /** Resolves a template name as the template itself, so no template files are needed. */
  private fun templateEngine() =
      SpringTemplateEngine().apply { setTemplateResolver(StringTemplateResolver()) }
}
