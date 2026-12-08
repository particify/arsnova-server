/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.compat

import net.particify.arsnova.core4.common.ServiceProperties
import net.particify.arsnova.core4.onboarding.OnboardingService
import net.particify.arsnova.core4.security.RoomCreationPolicy
import net.particify.arsnova.core4.security.securityProperties
import net.particify.arsnova.core4.system.config.UiProperties
import net.particify.arsnova.core4.user.LocalAccountPolicy
import net.particify.arsnova.core4.user.internal.LocalAccountProperties
import net.particify.arsnova.core4.user.internal.localAccount
import net.particify.arsnova.core4.user.sso.ExtendedSaml2RelyingPartyProperties
import net.particify.arsnova.core4.user.sso.LdapProperties
import net.particify.arsnova.core4.user.sso.OidcProperties
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito

private const val LOCAL_PROVIDER_ID = "user-db"
private const val REGISTRATION_DISABLED = "registrationDisabled"

/** What the local account settings change in the payload the v3 clients read. */
class LegacyConfigurationLocalAccountTests {
  @Test
  fun shouldPublishLocalProviderWhileEnabled() {
    Assertions.assertTrue(providerIds(localAccount()).contains(LOCAL_PROVIDER_ID))
  }

  @Test
  fun shouldOmitLocalProviderWhileDisabled() {
    Assertions.assertFalse(providerIds(localAccount(enabled = false)).contains(LOCAL_PROVIDER_ID))
  }

  @Test
  fun shouldPublishNoRegistrationSettingWhileSelfRegistrationIsEnabled() {
    Assertions.assertFalse(configuration(localAccount()).ui.containsKey(REGISTRATION_DISABLED))
  }

  @Test
  fun shouldDisableRegistrationWithoutSelfRegistration() {
    val ui = configuration(localAccount(selfRegistrationEnabled = false)).ui
    Assertions.assertEquals(true, ui[REGISTRATION_DISABLED])
  }

  @Test
  fun shouldDisableRegistrationWhileLocalAccountsAreDisabled() {
    val ui = configuration(localAccount(enabled = false)).ui
    Assertions.assertEquals(true, ui[REGISTRATION_DISABLED])
  }

  /** An operator who disabled registration by hand keeps that, self-registration or not. */
  @Test
  fun shouldKeepManuallyDisabledRegistration() {
    val ui = configuration(localAccount(), mapOf(REGISTRATION_DISABLED to true)).ui
    Assertions.assertEquals(true, ui[REGISTRATION_DISABLED])
  }

  private fun providerIds(localAccount: LocalAccountProperties) =
      configuration(localAccount).authenticationProviders.map { it.id }

  private fun configuration(localAccount: LocalAccountProperties, ui: Map<String, Any> = mapOf()) =
      LegacyConfigurationController(
              LdapProperties(),
              LocalAccountPolicy(localAccount),
              OidcProperties(),
              Mockito.mock(OnboardingService::class.java),
              RoomCreationPolicy(securityProperties()),
              ExtendedSaml2RelyingPartyProperties(),
              securityProperties(),
              ServiceProperties("arsnova", "http://localhost"),
              UiProperties(ui))
          .configuration()
}
