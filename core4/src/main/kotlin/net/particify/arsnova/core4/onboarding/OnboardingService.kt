/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.onboarding

import java.util.UUID
import net.particify.arsnova.core4.room.Room

interface OnboardingService {
  /**
   * Creates a room owned by [ownerId] and, for a feature using a template, copies the template
   * configured for [language] into it as an unpublished questionnaire. If that one is missing,
   * unpublished or deleted, it copies the English one instead, and if that is unusable too, the
   * room starts without one.
   */
  fun createRoom(feature: OnboardingFeature, language: String, name: String, ownerId: UUID): Room

  /** The languages a template is configured in, sorted, for each feature using one. */
  fun findTemplateLanguages(): Map<OnboardingFeature, List<String>>
}
