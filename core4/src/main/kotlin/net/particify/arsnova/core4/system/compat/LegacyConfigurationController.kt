/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.compat

import net.particify.arsnova.core4.common.ServiceProperties
import net.particify.arsnova.core4.onboarding.OnboardingService
import net.particify.arsnova.core4.security.RoomCreationPolicy
import net.particify.arsnova.core4.security.SecurityProperties
import net.particify.arsnova.core4.system.compat.LegacyConfigurationController.LegacyConfiguration.LegacyAuthenticationProvider
import net.particify.arsnova.core4.system.config.UiProperties
import net.particify.arsnova.core4.user.LocalAccountPolicy
import net.particify.arsnova.core4.user.sso.ExtendedSaml2RelyingPartyProperties
import net.particify.arsnova.core4.user.sso.LdapProperties
import net.particify.arsnova.core4.user.sso.OidcProperties
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.RestController

/** UI setting the web client reads to offer the onboarding features a template exists for. */
private const val ONBOARDING = "onboarding"

/** UI setting the web client reads to hide its registration entry points. */
private const val REGISTRATION_DISABLED = "registrationDisabled"

/** UI setting the web client reads to offer a session outliving the browsing of it. */
private const val REMEMBER_ME_ENABLED = "rememberMeEnabled"

@RestController
class LegacyConfigurationController(
    private val ldapProperties: LdapProperties,
    private val localAccountPolicy: LocalAccountPolicy,
    private val oidcProperties: OidcProperties,
    private val onboardingService: OnboardingService,
    private val roomCreationPolicy: RoomCreationPolicy,
    private val saml2Properties: ExtendedSaml2RelyingPartyProperties,
    private val securityProperties: SecurityProperties,
    private val serviceProperties: ServiceProperties,
    private val uiProperties: UiProperties
) {
  @GetMapping("/configuration")
  fun configuration(): LegacyConfiguration {
    return LegacyConfiguration(
        buildSaml2ProviderList()
            .plus(buildOidcProviderList())
            .plus(buildLocalProviderList())
            .plus(buildLdapProviderList())
            .plus(
                LegacyAuthenticationProvider(
                    id = "guest",
                    title = "guest",
                    order = 0,
                    allowedRoles =
                        allowedRoles(roomCreationPolicy.mayUnverifiedAccountsCreateRooms()),
                    type = LegacyAuthenticationProvider.Type.ANONYMOUS)),
        mapOf(),
        buildUiSettings())
  }

  private fun buildLocalProviderList(): List<LegacyAuthenticationProvider> {
    if (!localAccountPolicy.enabled) {
      return listOf()
    }
    return listOf(
        LegacyAuthenticationProvider(
            id = "user-db",
            title = serviceProperties.productName,
            order = 0,
            allowedRoles = allowedRoles(roomCreationPolicy.mayVerifiedAccountsCreateRooms()),
            type = LegacyAuthenticationProvider.Type.USERNAME_PASSWORD))
  }

  private fun buildLdapProviderList(): List<LegacyAuthenticationProvider> {
    return ldapProperties.registration.map {
      LegacyAuthenticationProvider(
          id = it.key.toString(),
          title = it.value.title,
          order = it.value.order,
          allowedRoles = allowedRoles(roomCreationPolicy.mayVerifiedAccountsCreateRooms()),
          type = LegacyAuthenticationProvider.Type.USERNAME_PASSWORD,
      )
    }
  }

  private fun buildSaml2ProviderList(): List<LegacyAuthenticationProvider> {
    return saml2Properties.registration.map {
      LegacyAuthenticationProvider(
          id = it.key.toString(),
          title = it.value.title,
          order = it.value.order,
          allowedRoles = allowedRoles(roomCreationPolicy.mayVerifiedAccountsCreateRooms()),
          type = LegacyAuthenticationProvider.Type.SSO,
      )
    }
  }

  private fun buildOidcProviderList(): List<LegacyAuthenticationProvider> {
    return oidcProperties.registration.map {
      LegacyAuthenticationProvider(
          id = it.key.toString(),
          title = it.value.title,
          order = it.value.order,
          allowedRoles = allowedRoles(roomCreationPolicy.mayVerifiedAccountsCreateRooms()),
          type = LegacyAuthenticationProvider.Type.SSO,
      )
    }
  }

  private fun buildUiSettings(): Map<String, Any> =
      uiProperties.ui
          .plus(onboardingSetting())
          .plus(registrationSetting())
          .plus(rememberMeSetting())

  /**
   * The setting is absent while no template is configured, so that a client offers no onboarding,
   * and a value an operator set wins.
   */
  private fun onboardingSetting(): Map<String, Any> {
    if (ONBOARDING in uiProperties.ui) return mapOf()
    val templateLanguages = onboardingService.findTemplateLanguages()
    return if (templateLanguages.isEmpty()) mapOf()
    else mapOf(ONBOARDING to mapOf("templateLanguages" to templateLanguages))
  }

  /**
   * The setting is only ever added, never set to `false`: a deployment which disabled registration
   * by hand keeps doing so, and the server can only be more restrictive than that hint.
   */
  private fun registrationSetting(): Map<String, Any> =
      if (localAccountPolicy.selfRegistrationEnabled) mapOf()
      else mapOf(REGISTRATION_DISABLED to true)

  /** The setting is absent unless the option exists, so that a client without it offers none. */
  private fun rememberMeSetting(): Map<String, Any> =
      if (securityProperties.login.rememberMeMaxAge != null) mapOf(REMEMBER_ME_ENABLED to true)
      else mapOf()

  /** The legacy moderator role is what clients read as permission to create rooms. */
  private fun allowedRoles(mayCreateRooms: Boolean): List<LegacyAuthenticationProvider.Role> {
    return if (mayCreateRooms)
        listOf(
            LegacyAuthenticationProvider.Role.MODERATOR,
            LegacyAuthenticationProvider.Role.PARTICIPANT)
    else listOf(LegacyAuthenticationProvider.Role.PARTICIPANT)
  }

  data class LegacyConfiguration(
      val authenticationProviders: List<LegacyAuthenticationProvider>,
      val features: Map<String, Any> = mapOf(),
      val ui: Map<String, Any> = mapOf()
  ) {
    data class LegacyAuthenticationProvider(
        val id: String,
        val title: String,
        val order: Int,
        val allowedRoles: List<Role>,
        val type: Type
    ) {
      enum class Role {
        MODERATOR,
        PARTICIPANT
      }

      enum class Type {
        USERNAME_PASSWORD,
        SSO,
        ANONYMOUS
      }
    }
  }
}
