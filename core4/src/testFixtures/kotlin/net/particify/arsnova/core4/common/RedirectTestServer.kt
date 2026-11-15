/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.common

import com.sun.net.httpserver.HttpServer
import com.sun.net.httpserver.HttpsConfigurator
import com.sun.net.httpserver.HttpsServer
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLContext

private const val STATUS_FOUND = 302
private const val NO_BODY = -1L

/**
 * Answers every request with a redirect to [location], over HTTPS when given an [SSLContext]. A
 * client's redirect behavior shows in whether the target then sees a request.
 */
class RedirectTestServer(private val location: String, sslContext: SSLContext? = null) {
  private val server: HttpServer =
      if (sslContext == null) {
        HttpServer.create(InetSocketAddress(0), 0)
      } else {
        HttpsServer.create(InetSocketAddress(0), 0).apply {
          httpsConfigurator = HttpsConfigurator(sslContext)
        }
      }
  private val requests = AtomicInteger()

  /** The server's origin, as `localhost` so that a certificate for that name matches. */
  val origin: String =
      "${if (sslContext == null) "http" else "https"}://localhost:${server.address.port}"

  val requestCount: Int
    get() = requests.get()

  init {
    server.createContext("/") {
      requests.incrementAndGet()
      it.responseHeaders.add("Location", location)
      it.sendResponseHeaders(STATUS_FOUND, NO_BODY)
      it.close()
    }
    server.start()
  }

  fun stop() {
    server.stop(0)
  }
}
