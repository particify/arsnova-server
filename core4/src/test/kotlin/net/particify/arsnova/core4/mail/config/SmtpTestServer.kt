/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.mail.config

import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Accepts every message over plain SMTP without authentication. A message is recorded before its
 * acceptance is confirmed, so it is there once sending returns.
 */
class SmtpTestServer {
  private val serverSocket = ServerSocket(0, 0, InetAddress.getLoopbackAddress())

  val port: Int = serverSocket.localPort

  /** The data of each message received, in order. */
  val messages: MutableList<String> = CopyOnWriteArrayList()

  init {
    Thread.ofVirtual().start {
      try {
        while (true) {
          val client = serverSocket.accept()
          Thread.ofVirtual().start { client.use(::converse) }
        }
      } catch (_: IOException) {
        // Stopped
      }
    }
  }

  fun stop() {
    serverSocket.close()
  }

  private fun converse(client: Socket) {
    val input = BufferedReader(InputStreamReader(client.getInputStream(), Charsets.US_ASCII))
    val output = PrintWriter(client.getOutputStream(), true, Charsets.US_ASCII)
    fun reply(line: String) = output.print("$line\r\n").also { output.flush() }
    reply("220 localhost ESMTP")
    while (true) {
      val command = input.readLine() ?: return
      when (command.substringBefore(' ').uppercase()) {
        "DATA" -> {
          reply("354 End data with <CR><LF>.<CR><LF>")
          messages.add(
              generateSequence { input.readLine() }.takeWhile { it != "." }.joinToString("\n"))
          reply("250 OK")
        }
        "QUIT" -> return reply("221 Bye")
        else -> reply("250 OK")
      }
    }
  }
}
