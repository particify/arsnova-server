/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.mail

import java.util.Locale

interface MailService {
  /** Whether a mail server and a sender are set, without which [sendMail] always fails. */
  val configured: Boolean

  fun sendMail(address: String, template: String, data: Map<String, Any>, locale: Locale)
}
