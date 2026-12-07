/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.common

import java.net.InetSocketAddress
import java.net.Proxy
import java.net.ProxySelector
import java.net.URI

/**
 * The HTTP proxy through which a connection to [host]:[port] is tunneled with CONNECT, or `null`
 * for a direct connection. It is the proxy the JVM's default [ProxySelector] picks for
 * `https://host:port`, so connections other than HTTP follow the same `https.proxyHost`,
 * `https.proxyPort` and `http.nonProxyHosts` properties as the HTTP clients. The address is
 * unresolved.
 */
fun selectTunnelProxy(host: String, port: Int): InetSocketAddress? =
    ProxySelector.getDefault()
        ?.select(URI("https", null, host, port, null, null, null))
        ?.firstOrNull { it.type() == Proxy.Type.HTTP }
        ?.address() as InetSocketAddress?
