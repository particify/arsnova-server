/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire

import java.util.UUID

interface TemplateRoomCopyService {
  /**
   * Copies the first of [templateIds] which is a published template into [roomId] as an unpublished
   * questionnaire which records the template it came from, and returns the questionnaire's id, or
   * null if none of them is. It checks no permission of the caller, so only a published template is
   * copied.
   */
  fun copyFirstPublishedTemplateToRoom(templateIds: List<UUID>, roomId: UUID): UUID?
}
