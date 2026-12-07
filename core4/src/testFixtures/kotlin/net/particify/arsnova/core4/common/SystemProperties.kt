/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.common

/** Runs [block] with [properties] set as system properties, and restores the previous values. */
fun <T> withSystemProperties(properties: Map<String, String>, block: () -> T): T {
  val previous = properties.keys.associateWith { System.getProperty(it) }
  properties.forEach { (name, value) -> System.setProperty(name, value) }
  try {
    return block()
  } finally {
    previous.forEach { (name, value) ->
      if (value == null) System.clearProperty(name) else System.setProperty(name, value)
    }
  }
}

/**
 * The properties which point the JVM's default proxy selector at a proxy on the loopback address
 * for HTTPS, and with that for the tunnels of other protocols. The default `http.nonProxyHosts`
 * exempt the loopback addresses every test server listens on, so another test's request is not
 * diverted while they are set.
 */
fun tunnelProxyProperties(proxyPort: Int): Map<String, String> =
    mapOf("https.proxyHost" to "localhost", "https.proxyPort" to proxyPort.toString())
