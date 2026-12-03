/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.mail

import java.util.Locale

interface MailService {
  /** Whether a mail server and a sender are set, without which [sendMail] always fails. */
  val configured: Boolean

  /**
   * Sends a mail whose template [data] is supplied only once the address has passed the cooldown,
   * so that what the mail carries, such as a newly issued code, comes into existence only for a
   * mail that is sent. If the supplier throws, nothing is sent.
   *
   * Whatever the supplier stores is not undone if sending fails afterwards. A caller must therefore
   * not run this within a transaction, since a rollback could then follow a mail already sent.
   */
  fun sendMail(address: String, template: String, locale: Locale, data: () -> Map<String, Any>)

  fun sendMail(address: String, template: String, data: Map<String, Any>, locale: Locale) =
      sendMail(address, template, locale) { data }
}
