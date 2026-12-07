/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.common

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

private const val END_OF_STREAM = -1
private const val LINE_FEED = '\n'.code
private const val REQUEST_LINE_PARTS = 3

/**
 * An HTTP proxy which answers every CONNECT request with a tunnel to [backendPort] on the loopback
 * address, whichever authority it names, or with a 403 if [refuseTunnels]. A host name which does
 * not resolve can thus be reached through this proxy only.
 */
class ConnectTestProxy(private val backendPort: Int, private val refuseTunnels: Boolean = false) {
  private val serverSocket = ServerSocket(0, 0, InetAddress.getLoopbackAddress())
  private val sockets = CopyOnWriteArrayList<Socket>()

  val port: Int = serverSocket.localPort

  /** The authorities of the CONNECT requests received, in order. */
  val connectAuthorities: MutableList<String> = CopyOnWriteArrayList()

  init {
    Thread.ofVirtual().start {
      try {
        while (true) {
          val client = serverSocket.accept().also { sockets.add(it) }
          Thread.ofVirtual().start { tunnel(client) }
        }
      } catch (_: IOException) {
        // Stopped
      }
    }
  }

  fun stop() {
    serverSocket.close()
    sockets.forEach { it.close() }
  }

  private fun tunnel(client: Socket) {
    try {
      val requestLine = readHead(client.getInputStream())
      val parts = requestLine.split(" ")
      if (parts.size != REQUEST_LINE_PARTS || parts[0] != "CONNECT") {
        client.getOutputStream().write("HTTP/1.1 405 Method Not Allowed\r\n\r\n".toByteArray())
        return
      }
      connectAuthorities.add(parts[1])
      if (refuseTunnels) {
        client.getOutputStream().write("HTTP/1.1 403 Forbidden\r\n\r\n".toByteArray())
        return
      }
      val backend = Socket(InetAddress.getLoopbackAddress(), backendPort).also { sockets.add(it) }
      client.getOutputStream().write("HTTP/1.1 200 Connection Established\r\n\r\n".toByteArray())
      Thread.ofVirtual().start { pipe(client, backend) }
      pipe(backend, client)
    } catch (_: IOException) {
      // The client or the backend went away.
    } finally {
      client.close()
    }
  }

  private fun pipe(from: Socket, to: Socket) {
    try {
      from.getInputStream().transferTo(to.getOutputStream())
      to.shutdownOutput()
    } catch (_: IOException) {
      to.close()
    }
  }

  /** Reads the request head byte by byte, leaving what follows it unread, and returns its line. */
  private fun readHead(input: InputStream): String {
    val lines = mutableListOf<String>()
    val line = ByteArrayOutputStream()
    while (lines.lastOrNull()?.isEmpty() != true) {
      val byte = input.read()
      if (byte == END_OF_STREAM) throw IOException("Connection closed before the request ended.")
      if (byte == LINE_FEED) {
        lines.add(line.toString(Charsets.US_ASCII).trimEnd('\r'))
        line.reset()
      } else {
        line.write(byte)
      }
    }
    return lines.first()
  }
}
