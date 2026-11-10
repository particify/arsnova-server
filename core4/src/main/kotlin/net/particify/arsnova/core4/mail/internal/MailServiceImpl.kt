/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.mail.internal

import jakarta.mail.internet.AddressException
import jakarta.mail.internet.InternetAddress
import jakarta.mail.internet.MimeMessage
import java.io.UnsupportedEncodingException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import net.particify.arsnova.core4.common.ServiceProperties
import net.particify.arsnova.core4.common.exception.InvalidInputException
import net.particify.arsnova.core4.mail.MailAddressTemporarilyBlockedException
import net.particify.arsnova.core4.mail.MailService
import net.particify.arsnova.core4.mail.config.MailProperties
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.boot.context.properties.source.InvalidConfigurationPropertyValueException
import org.springframework.mail.MailException
import org.springframework.mail.MailPreparationException
import org.springframework.mail.javamail.JavaMailSender
import org.springframework.mail.javamail.MimeMessageHelper
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Service
import org.thymeleaf.TemplateEngine
import org.thymeleaf.context.Context
import org.thymeleaf.templatemode.TemplateMode

@Service
class MailServiceImpl(
    private val mailSender: JavaMailSender,
    private val mailProperties: MailProperties,
    private val serviceProperties: ServiceProperties,
    private val textTemplateEngine: TemplateEngine,
    private val htmlTemplateEngine: TemplateEngine,
) : MailService {
  @Volatile var freshBlockedAddresses: MutableSet<String> = ConcurrentHashMap.newKeySet()
  @Volatile var staleBlockedAddresses: MutableSet<String> = ConcurrentHashMap.newKeySet()

  override val configured = mailProperties.host != null && mailProperties.senderAddress != null

  init {
    if (mailProperties.implicitTls != null) {
      throw InvalidConfigurationPropertyValueException(
          "mail.implicit-tls",
          mailProperties.implicitTls,
          "Replaced by mail.tls: implicit, the default on port 465.")
    }
  }

  // Half a mail configuration would only fail once the first mail is due, so it fails the start.
  init {
    if (mailProperties.senderAddress == null && mailProperties.host != null) {
      throw InvalidConfigurationPropertyValueException(
          "mail.host",
          mailProperties.host,
          "Requires mail.sender-address. Set both to send mail, or neither.")
    }
    if (mailProperties.host == null && mailProperties.senderAddress != null) {
      throw InvalidConfigurationPropertyValueException(
          "mail.sender-address",
          mailProperties.senderAddress,
          "Requires mail.host. Set both to send mail, or neither.")
    }
  }

  override fun sendMail(
      address: String,
      template: String,
      locale: Locale,
      data: () -> Map<String, Any>
  ) {
    val recipient = parseRecipient(address)
    if (!tryBlockAddress(recipient.address.lowercase())) {
      throw MailAddressTemporarilyBlockedException()
    }
    sendMail(recipient, template, data(), locale)
  }

  private fun sendMail(
      recipient: InternetAddress,
      template: String,
      data: Map<String, Any>,
      locale: Locale
  ) {
    val msg: MimeMessage = mailSender.createMimeMessage()
    val helper = MimeMessageHelper(msg, true, "UTF-8")
    try {
      msg.setHeader("Auto-Submitted", "auto-generated")
      setSender(helper)
      helper.setTo(recipient)
      helper.setSubject(processTemplate("${template}_subject", data, TemplateMode.TEXT, locale))
      helper.setText(
          processTemplate(template, data, TemplateMode.TEXT, locale),
          processTemplate(template, data, TemplateMode.HTML, locale))

      logger.info(
          "Sending mail \"{}\" from \"{}\" to \"{}\"", template, msg.from, recipient.address)
      mailSender.send(msg)
    } catch (e: MailException) {
      logger.warn("Mail \"{}\" could not be sent.", template, e)
      throw e
    } catch (e: jakarta.mail.MessagingException) {
      logger.warn("Mail \"{}\" could not be sent because of MessagingException.", template, e)
      throw MailPreparationException(e)
    } catch (e: UnsupportedEncodingException) {
      logger.error(
          "Mail \"{}\" could not be sent because of the use of an unsupported encoding.",
          template,
          e)
    }
  }

  /** Mail is only sent for local accounts, and those fail the start without it. */
  private fun setSender(helper: MimeMessageHelper) {
    val senderAddress = checkNotNull(mailProperties.senderAddress) { "Mail is not configured" }
    val senderName = mailProperties.senderName
    if (senderName == null) {
      helper.setFrom(senderAddress)
    } else {
      helper.setFrom(senderAddress, senderName)
    }
  }

  /**
   * Accepts a bare address only. JavaMail would otherwise also accept a display name, a comment or
   * an address list, and deliver to an address which is not the one stored for the account.
   */
  private fun parseRecipient(address: String): InternetAddress {
    val recipient =
        try {
          InternetAddress(address, true)
        } catch (e: AddressException) {
          throw InvalidInputException("Invalid recipient mail address", e)
        }
    if (recipient.personal != null || recipient.address != address) {
      throw InvalidInputException("Invalid recipient mail address")
    }
    return recipient
  }

  private fun processTemplate(
      template: String,
      data: Map<String, Any>,
      templateMode: TemplateMode,
      locale: Locale
  ): String {
    val footer =
        mailProperties.footer.find { it.language == locale.language }
            ?: mailProperties.footer.find { it.language == null }
    val context = Context(locale)
    context.setVariable("productName", serviceProperties.productName)
    context.setVariable("serviceUrl", serviceProperties.rootUrl)
    context.setVariable("footer", footer)
    context.setVariables(data)
    val engine =
        when (templateMode) {
          TemplateMode.TEXT -> this.textTemplateEngine
          TemplateMode.HTML -> this.htmlTemplateEngine
          else -> throw IllegalArgumentException("Unsupported TemplateMode")
        }
    val result = engine.process(template, context)
    logger.debug("Processed template {} for data ({}):\n{}", template, data, result)
    return result
  }

  private fun tryBlockAddress(address: String): Boolean {
    return !staleBlockedAddresses.contains(address) && freshBlockedAddresses.add(address)
  }

  /**
   * Clears the list of stale addresses and swaps it with the list of fresh addresses.
   *
   * Address blocking uses two separate lists, one for fresh addresses, which is used for inserting,
   * and one for stale addresses. These lists are swapped after a fixed interval. Since we do not
   * keep track of individual expiration times, the time an address is blocked may vary between the
   * configured number and 2x the number.
   */
  @Scheduled(
      fixedRateString = $$"${mail.address-blocklist-minimum-seconds}", timeUnit = TimeUnit.SECONDS)
  fun clearStaleBlockedAddresses() {
    staleBlockedAddresses.clear()
    val swap = freshBlockedAddresses
    freshBlockedAddresses = staleBlockedAddresses
    staleBlockedAddresses = swap
  }

  companion object {
    private val logger: Logger = LoggerFactory.getLogger(MailServiceImpl::class.java)
  }
}
