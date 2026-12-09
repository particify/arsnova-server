/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.onboarding.internal

import java.util.UUID
import net.particify.arsnova.core4.onboarding.OnboardingFeature
import org.springframework.boot.context.properties.ConfigurationProperties

@ConfigurationProperties(prefix = "onboarding")
data class OnboardingProperties(
    val templates: Map<OnboardingFeature, Map<String, UUID>> = emptyMap(),
)
