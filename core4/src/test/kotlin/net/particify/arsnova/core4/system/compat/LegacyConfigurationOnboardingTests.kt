/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.compat

import net.particify.arsnova.core4.common.ServiceProperties
import net.particify.arsnova.core4.onboarding.OnboardingFeature
import net.particify.arsnova.core4.onboarding.OnboardingService
import net.particify.arsnova.core4.security.RoomCreationPolicy
import net.particify.arsnova.core4.security.securityProperties
import net.particify.arsnova.core4.system.config.UiProperties
import net.particify.arsnova.core4.user.LocalAccountPolicy
import net.particify.arsnova.core4.user.internal.localAccount
import net.particify.arsnova.core4.user.sso.ExtendedSaml2RelyingPartyProperties
import net.particify.arsnova.core4.user.sso.LdapProperties
import net.particify.arsnova.core4.user.sso.OidcProperties
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito

private const val ONBOARDING = "onboarding"

/** The onboarding setting reflects the configured templates unless an operator set it. */
class LegacyConfigurationOnboardingTests {
  @Test
  fun shouldPublishTemplateLanguages() {
    val languages = mapOf(OnboardingFeature.QUIZ to listOf("de", "en"))
    Assertions.assertEquals(
        mapOf("templateLanguages" to languages), uiSettings(languages)[ONBOARDING])
  }

  @Test
  fun shouldPublishNoSettingWithoutTemplates() {
    Assertions.assertFalse(uiSettings(mapOf()).containsKey(ONBOARDING))
  }

  @Test
  fun shouldKeepOperatorSetting() {
    val operatorValue = mapOf("templateLanguages" to mapOf<String, Any>())
    val ui =
        uiSettings(
            mapOf(OnboardingFeature.SURVEY to listOf("en")), mapOf(ONBOARDING to operatorValue))
    Assertions.assertEquals(operatorValue, ui[ONBOARDING])
  }

  private fun uiSettings(
      templateLanguages: Map<OnboardingFeature, List<String>>,
      ui: Map<String, Any> = mapOf()
  ): Map<String, Any> {
    val onboardingService = Mockito.mock(OnboardingService::class.java)
    Mockito.`when`(onboardingService.findTemplateLanguages()).thenReturn(templateLanguages)
    val properties = securityProperties()
    val controller =
        LegacyConfigurationController(
            LdapProperties(),
            LocalAccountPolicy(localAccount()),
            OidcProperties(),
            onboardingService,
            RoomCreationPolicy(properties),
            ExtendedSaml2RelyingPartyProperties(),
            properties,
            ServiceProperties("arsnova", "http://localhost"),
            UiProperties(ui))
    return controller.configuration().ui
  }
}
