/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.security.config

import jakarta.servlet.DispatcherType
import net.particify.arsnova.core4.common.PublicRoutes
import net.particify.arsnova.core4.common.ServiceProperties
import net.particify.arsnova.core4.security.internal.AuthenticationSuccessHandler
import net.particify.arsnova.core4.security.internal.ChallengeJwtAuthenticationFilter
import net.particify.arsnova.core4.security.internal.DiscardingOAuth2AuthorizedClientRepository
import net.particify.arsnova.core4.security.internal.Http401UnauthenticatedEntryPoint
import net.particify.arsnova.core4.security.internal.HttpBasicPrincipalFilter
import net.particify.arsnova.core4.security.internal.OidcAuthenticationFailureHandler
import net.particify.arsnova.core4.security.internal.OidcClientRegistrationRepository
import net.particify.arsnova.core4.security.internal.RefreshAuthenticationFilter
import net.particify.arsnova.core4.security.internal.RefreshableRelyingPartyRegistrationRepository
import net.particify.arsnova.core4.security.internal.ReusableChallengeAuthenticationFilter
import net.particify.arsnova.core4.security.internal.Saml2AssertionConsumerServiceConfigurer
import net.particify.arsnova.core4.security.internal.Saml2AuthenticationFailureHandler
import net.particify.arsnova.core4.security.internal.Saml2ResponseValidation
import net.particify.arsnova.core4.security.internal.Saml2SpMetadataFactory
import net.particify.arsnova.core4.security.internal.UserAuthorities
import net.particify.arsnova.core4.security.internal.UserJwtAuthenticationFilter
import net.particify.arsnova.core4.user.ADMIN_ROLE
import net.particify.arsnova.core4.user.sso.ExtendedSaml2RelyingPartyProperties
import net.particify.arsnova.core4.user.sso.OidcLoginUserService
import net.particify.arsnova.core4.user.sso.OidcProperties
import net.particify.arsnova.core4.user.sso.Saml2ResponseAuthenticationConverter
import org.slf4j.LoggerFactory
import org.springframework.boot.http.client.HttpClientSettings
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.env.Environment
import org.springframework.security.authentication.AuthenticationManager
import org.springframework.security.authentication.ProviderManager
import org.springframework.security.config.Customizer
import org.springframework.security.config.ObjectPostProcessor
import org.springframework.security.config.annotation.SecurityConfigurerAdapter
import org.springframework.security.config.annotation.authentication.builders.AuthenticationManagerBuilder
import org.springframework.security.config.annotation.web.builders.HttpSecurity
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer
import org.springframework.security.config.http.SessionCreationPolicy
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter
import org.springframework.security.saml2.provider.service.authentication.AbstractSaml2AuthenticationRequest
import org.springframework.security.saml2.provider.service.authentication.OpenSaml5AuthenticationProvider
import org.springframework.security.saml2.provider.service.metadata.Saml2MetadataResponseResolver
import org.springframework.security.saml2.provider.service.registration.RelyingPartyRegistrationRepository
import org.springframework.security.saml2.provider.service.web.HttpSessionSaml2AuthenticationRequestRepository
import org.springframework.security.saml2.provider.service.web.Saml2AuthenticationRequestRepository
import org.springframework.security.web.DefaultSecurityFilterChain
import org.springframework.security.web.SecurityFilterChain
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter
import org.springframework.security.web.authentication.www.BasicAuthenticationFilter

private val logger = LoggerFactory.getLogger(SecurityConfiguration::class.java)

@Configuration
@EnableWebSecurity
@Suppress("LongMethod")
class SecurityConfiguration(
    private val refreshAuthenticationFilter: RefreshAuthenticationFilter,
    private val challengeJwtAuthenticationFilter: ChallengeJwtAuthenticationFilter,
    private val reusableChallengeAuthenticationFilter: ReusableChallengeAuthenticationFilter,
    private val userAuthorities: UserAuthorities,
    private val userJwtAuthenticationFilter: UserJwtAuthenticationFilter,
    private val httpClientSettings: HttpClientSettings
) {
  @Bean
  fun filterChain(
      environment: Environment,
      http: HttpSecurity,
      authenticationSuccessHandler: AuthenticationSuccessHandler,
      converter: Saml2ResponseAuthenticationConverter,
      saml2Properties: ExtendedSaml2RelyingPartyProperties,
      relyingPartyRegistrations: RelyingPartyRegistrationRepository?,
      saml2AuthenticationRequestRepository:
          Saml2AuthenticationRequestRepository<AbstractSaml2AuthenticationRequest>,
      oidcProperties: OidcProperties,
      oidcLoginUserService: OidcLoginUserService,
      publicRoutesList: List<PublicRoutes>,
      configurers: List<SecurityConfigurerAdapter<DefaultSecurityFilterChain, HttpSecurity>>
  ): SecurityFilterChain {
    val publicRoutes = publicRoutesList.flatMap { it.routes }
    if (publicRoutes.isNotEmpty()) {
      logger.debug("Additional public routes: {}", publicRoutes)
    }
    if (environment.activeProfiles.contains("dev")) {
      http
          .httpBasic(Customizer.withDefaults())
          .addFilterAfter(
              HttpBasicPrincipalFilter(userAuthorities), BasicAuthenticationFilter::class.java)
          .authorizeHttpRequests { authorize -> authorize.requestMatchers("/graphiql").permitAll() }
    }
    for (configurer in configurers) {
      http.with(configurer, Customizer.withDefaults())
    }
    http
        .csrf(AbstractHttpConfigurer<*, *>::disable)
        .cors(AbstractHttpConfigurer<*, *>::disable)
        .sessionManagement { it.sessionCreationPolicy(SessionCreationPolicy.STATELESS) }
        .authorizeHttpRequests { authorize ->
          authorize
              .dispatcherTypeMatchers(DispatcherType.ERROR)
              .permitAll()
              .requestMatchers("/graphql")
              .authenticated()
              .requestMatchers(
                  "/auth/sso/**",
                  "/challenge",
                  "/configuration",
                  "/graphql/ws",
                  "/jwt",
                  *publicRoutes.toTypedArray())
              .permitAll()
              .requestMatchers(EndpointRequest.to("health"))
              .permitAll()
              .requestMatchers(EndpointRequest.to("info", "metrics", "prometheus"))
              .hasAnyRole(ADMIN_ROLE, "OBSERVABILITY")
              .requestMatchers(EndpointRequest.toAnyEndpoint())
              .hasRole(ADMIN_ROLE)
        }
        .addFilterBefore(
            refreshAuthenticationFilter, UsernamePasswordAuthenticationFilter::class.java)
        .addFilterBefore(
            reusableChallengeAuthenticationFilter, UsernamePasswordAuthenticationFilter::class.java)
        .addFilterBefore(
            challengeJwtAuthenticationFilter, UsernamePasswordAuthenticationFilter::class.java)
        .addFilterBefore(
            userJwtAuthenticationFilter, UsernamePasswordAuthenticationFilter::class.java)
        .exceptionHandling { it.authenticationEntryPoint(Http401UnauthenticatedEntryPoint()) }
    // Use separate Configurer to ensure that the catch-all is executed last after other
    // Configurers.
    http.with(
        object : AbstractHttpConfigurer<Nothing, HttpSecurity>() {
          override fun configure(http: HttpSecurity) {
            http.authorizeHttpRequests { it.anyRequest().authenticated() }
          }
        })
    if (saml2Properties.registration.isNotEmpty()) {
      val samlAuthenticationProvider = OpenSaml5AuthenticationProvider()
      val responseValidation = Saml2ResponseValidation(saml2Properties)
      samlAuthenticationProvider.setResponseValidator(responseValidation.responseValidator())
      samlAuthenticationProvider.setAssertionValidator(responseValidation.assertionValidator())
      samlAuthenticationProvider.setResponseAuthenticationConverter(converter)
      val samlAuthenticationManager = ProviderManager(samlAuthenticationProvider)
      // One handler for both, so a change to how a failed login is answered lands once.
      val samlAuthenticationFailureHandler = Saml2AuthenticationFailureHandler(saml2Properties)
      http
          .saml2Login {
            it.authenticationManager(samlAuthenticationManager)
                .successHandler(authenticationSuccessHandler)
                .failureHandler(samlAuthenticationFailureHandler)
          }
          .saml2Logout(Customizer.withDefaults())
          .saml2Metadata(Customizer.withDefaults())
          .with(
              Saml2AssertionConsumerServiceConfigurer(
                  checkNotNull(relyingPartyRegistrations),
                  saml2Properties,
                  samlAuthenticationManager,
                  authenticationSuccessHandler,
                  samlAuthenticationFailureHandler,
                  saml2AuthenticationRequestRepository),
              Customizer.withDefaults())
    }
    if (oidcProperties.registration.isNotEmpty()) {
      configureOidcLogin(http, oidcProperties, oidcLoginUserService, authenticationSuccessHandler)
    }
    return http.build()
  }

  /**
   * The repository is handed to the configurer rather than published as a bean, so a lookup by type
   * in the application context does not find it. The configurer does publish it as a shared object
   * of this chain, though: another configurer keeping client registrations of its own has to be
   * given them explicitly rather than look them up there.
   *
   * Nothing reuses the provider's tokens once the account is provisioned, so they are not stored.
   */
  private fun configureOidcLogin(
      http: HttpSecurity,
      oidcProperties: OidcProperties,
      oidcLoginUserService: OidcLoginUserService,
      authenticationSuccessHandler: AuthenticationSuccessHandler
  ) {
    val failureHandler = OidcAuthenticationFailureHandler(oidcProperties.registration.keys)
    http.oauth2Login {
      it.clientRegistrationRepository(
              OidcClientRegistrationRepository(oidcProperties, httpClientSettings))
          .authorizedClientRepository(DiscardingOAuth2AuthorizedClientRepository)
          .userInfoEndpoint { userInfo -> userInfo.oidcUserService(oidcLoginUserService) }
          .successHandler(authenticationSuccessHandler)
          .failureHandler(failureHandler)
          .withObjectPostProcessor(
              object : ObjectPostProcessor<OAuth2AuthorizationRequestRedirectFilter> {
                override fun <O : OAuth2AuthorizationRequestRedirectFilter> postProcess(
                    filter: O
                ): O {
                  filter.setAuthenticationFailureHandler(failureHandler)
                  return filter
                }
              })
    }
  }

  @Bean
  fun authenticationManager(http: HttpSecurity): AuthenticationManager {
    return http.getSharedObject(AuthenticationManagerBuilder::class.java).build()
  }

  /**
   * Shared, so a configured assertion consumer service finds the authentication request the default
   * one stored. Two instances would reject every response carrying an `InResponseTo`.
   */
  @Bean
  fun saml2AuthenticationRequestRepository():
      Saml2AuthenticationRequestRepository<AbstractSaml2AuthenticationRequest> =
      HttpSessionSaml2AuthenticationRequestRepository()

  /** Picked up by `Saml2MetadataConfigurer`, which prefers a bean over its own default. */
  @Bean
  fun saml2MetadataResponseResolver(
      relyingPartyRegistrations: RelyingPartyRegistrationRepository?,
      serviceProperties: ServiceProperties,
      saml2Properties: ExtendedSaml2RelyingPartyProperties
  ): Saml2MetadataResponseResolver? =
      relyingPartyRegistrations?.let {
        Saml2SpMetadataFactory(serviceProperties.productName, saml2Properties)
            .metadataResponseResolver(it)
      }

  @Bean
  fun relyingPartyRegistrations(
      saml2Properties: ExtendedSaml2RelyingPartyProperties
  ): RelyingPartyRegistrationRepository? =
      if (saml2Properties.registration.isEmpty()) null
      else RefreshableRelyingPartyRegistrationRepository(saml2Properties, httpClientSettings)
}
