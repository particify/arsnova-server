/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.mail.config

import net.particify.arsnova.common.util.YamlPropertiesLoader
import org.springframework.context.ApplicationContext
import org.springframework.context.MessageSource
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.context.support.ReloadableResourceBundleMessageSource
import org.springframework.mail.javamail.JavaMailSenderImpl
import org.thymeleaf.TemplateEngine
import org.thymeleaf.spring6.SpringTemplateEngine
import org.thymeleaf.spring6.templateresolver.SpringResourceTemplateResolver
import org.thymeleaf.templatemode.TemplateMode

private const val SMTPS_PORT = 465

@Configuration
class MailConfiguration {
  @Bean
  fun mailSender(mailProperties: MailProperties): JavaMailSenderImpl {
    val mailSender = JavaMailSenderImpl()
    applyTls(mailSender, mailProperties)
    mailSender.host = mailProperties.host
    if (mailProperties.port > 0) {
      mailSender.port = mailProperties.port
    }
    if (!mailProperties.username.isNullOrEmpty() && !mailProperties.password.isNullOrEmpty()) {
      mailSender.username = mailProperties.username
      mailSender.password = mailProperties.password
      mailSender.javaMailProperties.setProperty("mail.smtp.auth", "true")
      mailSender.javaMailProperties.setProperty("mail.smtps.auth", "true")
    }
    return mailSender
  }

  private fun applyTls(mailSender: JavaMailSenderImpl, mailProperties: MailProperties) {
    val tls =
        mailProperties.tls
            ?: if (mailProperties.port == SMTPS_PORT) MailProperties.Tls.IMPLICIT
            else MailProperties.Tls.STARTTLS
    when (tls) {
      MailProperties.Tls.IMPLICIT ->
          mailSender.javaMailProperties.setProperty("mail.transport.protocol", "smtps")
      // Required rather than only enabled, so a server without STARTTLS fails the send instead of
      // receiving the mail in clear text.
      MailProperties.Tls.STARTTLS -> {
        mailSender.javaMailProperties.setProperty("mail.smtp.starttls.enable", "true")
        mailSender.javaMailProperties.setProperty("mail.smtp.starttls.required", "true")
      }
      MailProperties.Tls.NONE -> {}
    }
  }

  fun textTemplateResolver(applicationContext: ApplicationContext): SpringResourceTemplateResolver {
    val resolver = SpringResourceTemplateResolver()
    resolver.setApplicationContext(applicationContext)
    resolver.prefix = "classpath:/templates/mail/"
    resolver.suffix = ".txt"
    resolver.templateMode = TemplateMode.TEXT
    return resolver
  }

  @Bean
  fun textTemplateEngine(applicationContext: ApplicationContext): TemplateEngine {
    val engine = SpringTemplateEngine()
    engine.setTemplateResolver(textTemplateResolver(applicationContext))
    engine.setTemplateEngineMessageSource(mailMessageSource())
    return engine
  }

  fun htmlTemplateResolver(applicationContext: ApplicationContext): SpringResourceTemplateResolver {
    val resolver = SpringResourceTemplateResolver()
    resolver.setApplicationContext(applicationContext)
    resolver.prefix = "classpath:/templates/mail/"
    resolver.suffix = ".html"
    resolver.templateMode = TemplateMode.HTML
    return resolver
  }

  @Bean
  fun htmlTemplateEngine(applicationContext: ApplicationContext): TemplateEngine {
    val engine = SpringTemplateEngine()
    engine.setTemplateResolver(htmlTemplateResolver(applicationContext))
    engine.setTemplateEngineMessageSource(mailMessageSource())
    return engine
  }

  @Bean
  fun mailMessageSource(): MessageSource {
    val messageSource = ReloadableResourceBundleMessageSource()
    messageSource.setBasename("classpath:messages/mail")
    messageSource.setPropertiesPersister(YamlPropertiesLoader())
    messageSource.setFileExtensions(mutableListOf(".yml", ".yaml"))
    return messageSource
  }
}
