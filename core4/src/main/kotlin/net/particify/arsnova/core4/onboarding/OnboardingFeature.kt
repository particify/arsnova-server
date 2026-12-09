/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.onboarding

/** A feature a visitor tries out first, in a room of their own which only a template may fill. */
enum class OnboardingFeature(val usesTemplate: Boolean) {
  LIVE_FEEDBACK(false),
  QNA(false),
  QUIZ(true),
  SURVEY(true)
}
