/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.security.internal

import com.unboundid.ldap.listener.InMemoryDirectoryServer
import com.unboundid.ldap.listener.InMemoryDirectoryServerConfig
import com.unboundid.ldap.listener.InMemoryListenerConfig
import java.net.InetAddress
import java.security.cert.CertificateException
import java.util.UUID
import javax.net.ssl.SSLContext
import net.particify.arsnova.core4.common.ConnectTestProxy
import net.particify.arsnova.core4.common.LocalhostTlsCertificate
import net.particify.arsnova.core4.common.tunnelProxyProperties
import net.particify.arsnova.core4.common.withSystemProperties
import net.particify.arsnova.core4.user.sso.LdapProperties
import net.particify.arsnova.core4.user.sso.LdapUserDetailsContextMapperFactory
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.mockito.Mockito
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken
import org.springframework.security.core.Authentication
import org.springframework.security.ldap.userdetails.LdapUserDetails
import org.springframework.security.ldap.userdetails.LdapUserDetailsMapper

private const val BASE_DN = "dc=example,dc=com"
private const val USER_ID = "proxied-user"
private const val USER_DN = "uid=$USER_ID,$BASE_DN"
private const val PASSWORD = "tunneled-secret"
private val PROVIDER_ID = UUID.fromString("5b0f3c4e-8d2a-4f61-9c7e-2a1d6e3b9f40")

/** Does not resolve, so the directory is reached under this name only through the proxy. */
private const val UNRESOLVABLE_HOST = "ldap.invalid"
private const val OTHER_UNRESOLVABLE_HOST = "other-ldap.invalid"

/**
 * JNDI asks the proxy selector on every connection, so the proxy properties are set for the whole
 * bind. The directory presents a certificate for [UNRESOLVABLE_HOST] over LDAPS.
 */
class LdapProxyTests {
  private val certificate = LocalhostTlsCertificate(UNRESOLVABLE_HOST)
  private val directoryServer = startDirectoryServer()
  private var proxy: ConnectTestProxy? = null

  @AfterEach
  fun stopServers() {
    proxy?.stop()
    directoryServer.close()
  }

  @Test
  fun shouldBindThroughProxyFromSystemProperties() {
    val proxy = startProxy(LDAP_LISTENER)
    withSystemProperties(tunnelProxyProperties(proxy.port)) {
      assertAuthenticates(url("ldap", UNRESOLVABLE_HOST, LDAP_LISTENER))
    }
    Assertions.assertEquals(
        listOf(authority(UNRESOLVABLE_HOST, LDAP_LISTENER)), proxy.connectAuthorities)
  }

  @Test
  fun shouldBindOverTlsThroughProxyFromSystemProperties() {
    val proxy = startProxy(LDAPS_LISTENER)
    withTrustedCertificate {
      withSystemProperties(tunnelProxyProperties(proxy.port)) {
        assertAuthenticates(url("ldaps", UNRESOLVABLE_HOST, LDAPS_LISTENER))
      }
    }
    Assertions.assertEquals(
        listOf(authority(UNRESOLVABLE_HOST, LDAPS_LISTENER)), proxy.connectAuthorities)
  }

  /** The tunnel ends at the right server, but the URL names a host its certificate does not. */
  @Test
  fun shouldRejectCertificateForOtherHostThroughProxy() {
    val proxy = startProxy(LDAPS_LISTENER)
    val exception = withTrustedCertificate {
      withSystemProperties(tunnelProxyProperties(proxy.port)) {
        assertThrows<Exception> {
          authenticate(url("ldaps", OTHER_UNRESOLVABLE_HOST, LDAPS_LISTENER))
        }
      }
    }
    Assertions.assertEquals(
        listOf(authority(OTHER_UNRESOLVABLE_HOST, LDAPS_LISTENER)), proxy.connectAuthorities)
    Assertions.assertTrue(
        generateSequence<Throwable>(exception) { it.cause }.any { it is CertificateException },
        "Expected a certificate failure, got: $exception")
  }

  /**
   * `localhost` resolves, but an egress proxy allows host names, so it has to see the name. Only an
   * empty `http.nonProxyHosts` lifts the loopback exemption; that diverts no other test's request,
   * as none runs meanwhile.
   */
  @Test
  fun shouldNameResolvableHostToProxy() {
    val proxy = startProxy(LDAP_LISTENER)
    val properties = tunnelProxyProperties(proxy.port) + ("http.nonProxyHosts" to "")
    withSystemProperties(properties) {
      assertAuthenticates(url("ldap", "localhost", LDAP_LISTENER))
    }
    Assertions.assertEquals(listOf(authority("localhost", LDAP_LISTENER)), proxy.connectAuthorities)
  }

  @Test
  fun shouldFailWhenProxyRefusesTunnel() {
    val proxy = startProxy(LDAP_LISTENER, refuseTunnels = true)
    val exception =
        withSystemProperties(tunnelProxyProperties(proxy.port)) {
          assertThrows<Exception> { authenticate(url("ldap", UNRESOLVABLE_HOST, LDAP_LISTENER)) }
        }
    Assertions.assertEquals(
        listOf(authority(UNRESOLVABLE_HOST, LDAP_LISTENER)), proxy.connectAuthorities)
    Assertions.assertTrue(
        generateSequence<Throwable>(exception) { it.cause }
            .any { it.message?.contains("403") == true },
        "Expected the proxy's refusal, got: $exception")
  }

  @Test
  fun shouldBindDirectlyWithoutProxyProperties() {
    assertAuthenticates(url("ldap", "localhost", LDAP_LISTENER))
  }

  private fun assertAuthenticates(url: String) {
    val principal = authenticate(url).principal as LdapUserDetails
    Assertions.assertEquals(USER_DN, principal.dn)
  }

  private fun authenticate(url: String): Authentication {
    val registration = LdapProperties.Registration(url = url, userDnPattern = "uid={0}")
    val mapperFactory = Mockito.mock(LdapUserDetailsContextMapperFactory::class.java)
    Mockito.`when`(mapperFactory.create(PROVIDER_ID)).thenReturn(LdapUserDetailsMapper())
    val registry =
        LdapAuthenticationProviderRegistry(
            LdapProperties(mapOf(PROVIDER_ID to registration)), mapperFactory) {}
    return checkNotNull(registry.findByProviderId(PROVIDER_ID))
        .authenticate(UsernamePasswordAuthenticationToken.unauthenticated(USER_ID, PASSWORD))
  }

  private fun url(scheme: String, host: String, listener: String) =
      "$scheme://${authority(host, listener)}/$BASE_DN"

  private fun authority(host: String, listener: String) =
      "$host:${directoryServer.getListenPort(listener)}"

  private fun startProxy(listener: String, refuseTunnels: Boolean = false) =
      ConnectTestProxy(directoryServer.getListenPort(listener), refuseTunnels).also { proxy = it }

  /** JNDI's LDAPS sockets come from the JVM's default TLS context, as they do without a proxy. */
  private fun <T> withTrustedCertificate(block: () -> T): T {
    val previous = SSLContext.getDefault()
    SSLContext.setDefault(certificate.clientSslBundle.createSslContext())
    try {
      return block()
    } finally {
      SSLContext.setDefault(previous)
    }
  }

  private fun startDirectoryServer(): InMemoryDirectoryServer {
    val loopback = InetAddress.getLoopbackAddress()
    val serverSocketFactory = certificate.serverSslContext().serverSocketFactory
    val config = InMemoryDirectoryServerConfig(BASE_DN)
    config.setListenerConfigs(
        InMemoryListenerConfig.createLDAPConfig(LDAP_LISTENER, loopback, 0, null),
        InMemoryListenerConfig.createLDAPSConfig(
            LDAPS_LISTENER, loopback, 0, serverSocketFactory, null))
    val server = InMemoryDirectoryServer(config)
    server.add("dn: $BASE_DN", "objectClass: domain", "dc: example")
    server.add(
        "dn: $USER_DN",
        "objectClass: inetOrgPerson",
        "uid: $USER_ID",
        "cn: Proxied User",
        "sn: User",
        "userPassword: $PASSWORD")
    server.startListening()
    return server
  }

  private companion object {
    const val LDAP_LISTENER = "LDAP"
    const val LDAPS_LISTENER = "LDAPS"
  }
}
