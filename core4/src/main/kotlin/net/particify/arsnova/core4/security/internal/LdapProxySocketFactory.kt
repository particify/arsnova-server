/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.security.internal

import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Proxy
import java.net.Socket
import java.net.SocketException
import java.net.URI
import java.time.Duration
import javax.net.SocketFactory
import javax.net.ssl.SSLSocketFactory
import net.particify.arsnova.core4.common.selectTunnelProxy

/**
 * JNDI environment key for the class name of a socket factory, which it gets via `getDefault()`.
 */
const val LDAP_SOCKET_FACTORY_PROPERTY = "java.naming.ldap.factory.socket"

private const val LDAP_DEFAULT_PORT = 389
private const val LDAPS_DEFAULT_PORT = 636
private const val LDAPS_SCHEME = "ldaps"

/**
 * Bounds connecting, including the wait for the proxy's answer. JNDI passes its connect timeout to
 * unconnected sockets only, which the factories cannot offer, see [connectSocket].
 */
private val CONNECT_TIMEOUT = Duration.ofSeconds(5)

/**
 * Opens plain LDAP connections, through a CONNECT tunnel where [selectTunnelProxy] picks a proxy.
 */
class LdapProxySocketFactory : SocketFactory() {
  companion object {
    /**
     * Hides the inherited `SocketFactory.getDefault()` from JNDI's reflective lookup. Its own
     * return type keeps the JVM signature apart, which Kotlin requires.
     */
    @JvmStatic fun getDefault() = LdapProxySocketFactory()

    /**
     * The socket factory which tunnels connections to [urls] through the proxy [selectTunnelProxy]
     * picks, or `null` if it picks none for any of them, so that JNDI keeps its own.
     */
    fun forUrls(urls: Array<String>): Class<out SocketFactory>? {
      val uris = urls.map(URI::create)
      val proxied =
          uris.any { uri ->
            val tls = uri.scheme.equals(LDAPS_SCHEME, ignoreCase = true)
            val port =
                if (uri.port > 0) uri.port else if (tls) LDAPS_DEFAULT_PORT else LDAP_DEFAULT_PORT
            uri.host != null && selectTunnelProxy(uri.host, port) != null
          }
      if (!proxied) return null
      val schemes = uris.map { it.scheme.lowercase() }.toSet()
      require(schemes.size == 1) {
        "The URLs of an LDAP registration need to share their scheme to be reached through a proxy."
      }
      return if (schemes.single() == LDAPS_SCHEME) LdapsProxySocketFactory::class.java
      else LdapProxySocketFactory::class.java
    }
  }

  /** See [connectSocket]. */
  override fun createSocket(): Socket = throw unconnectedSocketsUnsupported()

  override fun createSocket(host: String, port: Int): Socket = connectSocket(host, port)

  override fun createSocket(host: InetAddress, port: Int): Socket =
      createSocket(host.hostAddress, port)

  override fun createSocket(host: String, port: Int, localHost: InetAddress?, localPort: Int) =
      throw localAddressUnsupported()

  override fun createSocket(host: InetAddress, port: Int, localHost: InetAddress?, localPort: Int) =
      throw localAddressUnsupported()
}

/**
 * Opens LDAPS connections, through a CONNECT tunnel where [selectTunnelProxy] picks a proxy, with
 * TLS inside the tunnel. JNDI identifies the server against the URL's host name on every
 * `SSLSocket` it is given, as for one it creates itself, so the tunnel does not bypass that check.
 * It also bounds the TLS handshake by the registration's connect timeout.
 */
class LdapsProxySocketFactory : SocketFactory() {
  companion object {
    /** See [LdapProxySocketFactory.getDefault]. */
    @JvmStatic fun getDefault() = LdapsProxySocketFactory()
  }

  /** See [connectSocket]. */
  override fun createSocket(): Socket = throw unconnectedSocketsUnsupported()

  override fun createSocket(host: String, port: Int): Socket {
    val tlsSocketFactory = SSLSocketFactory.getDefault() as SSLSocketFactory
    return tlsSocketFactory.createSocket(connectSocket(host, port), host, port, true)
  }

  override fun createSocket(host: InetAddress, port: Int): Socket =
      createSocket(host.hostAddress, port)

  override fun createSocket(host: String, port: Int, localHost: InetAddress?, localPort: Int) =
      throw localAddressUnsupported()

  override fun createSocket(host: InetAddress, port: Int, localHost: InetAddress?, localPort: Int) =
      throw localAddressUnsupported()
}

/**
 * Connects to [host]:[port] through the proxy [selectTunnelProxy] picks, or directly.
 *
 * The JDK's HTTP proxy socket sends the CONNECT request itself, but it has to be created for its
 * proxy, before JNDI would name the target to an unconnected socket. The factories therefore refuse
 * unconnected sockets, which makes JNDI call them with host and port instead.
 *
 * That socket names a resolved target to the proxy by its IP address, so the target is passed
 * unresolved for the proxy to see the host name. The proxy's answer is bounded by the read timeout
 * set before connecting.
 */
private fun connectSocket(host: String, port: Int): Socket {
  val timeout = CONNECT_TIMEOUT.toMillis().toInt()
  val proxy = selectTunnelProxy(host, port)
  if (proxy == null) {
    return Socket().apply { connect(InetSocketAddress(host, port), timeout) }
  }
  return Socket(Proxy(Proxy.Type.HTTP, proxy)).apply {
    soTimeout = timeout
    connect(InetSocketAddress.createUnresolved(host, port), timeout)
    soTimeout = 0
  }
}

private fun unconnectedSocketsUnsupported() =
    SocketException("Unconnected sockets are not supported.")

private fun localAddressUnsupported() = SocketException("Binding a local address is not supported.")
