/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.onboarding.internal.api

import net.particify.arsnova.core4.common.LanguageIso639
import net.particify.arsnova.core4.onboarding.OnboardingFeature

data class CreateOnboardingRoomInput(
    val feature: OnboardingFeature,
    @field:LanguageIso639 val language: String,
    val name: String,
)
