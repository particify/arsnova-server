/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URLDecoder
import tools.jackson.module.kotlin.readValue

/** The documents `_all_docs` is asked for. */
private val DOCUMENT_DESIGNS = listOf("Content", "ContentGroupTemplate", "ContentTemplate")

/**
 * Answers the CouchDB requests of the migration from [MigrationFixtures]: the `by_id` views and
 * `_all_docs` by keys. Other views have no rows.
 */
class CouchdbStub : AutoCloseable {
  private val objectMapper = MigrationFixtures.objectMapper
  private val docsByDesign = mutableMapOf<String, List<Map<String, Any?>>>()

  private val server: HttpServer =
      HttpServer.create(InetSocketAddress("localhost", 0), 0).apply {
        createContext("/") { exchange -> respond(exchange, rows(exchange)) }
        start()
      }

  val url: String
    get() = "http://localhost:${server.address.port}/arsnova3"

  override fun close() = server.stop(0)

  private fun rows(exchange: HttpExchange): List<Map<String, Any?>> {
    val path = exchange.requestURI.path.removePrefix("/arsnova3")
    val params = parameters(exchange.requestURI.rawQuery)
    return when {
      path == "/_all_docs" -> allDocs(exchange)
      path.endsWith("/_view/by_id") -> byId(path.split("/")[2], params)
      else -> listOf()
    }
  }

  private fun byId(design: String, params: Map<String, String>): List<Map<String, Any?>> {
    val startKey = params["startkey"]?.let { objectMapper.readValue<String>(it) } ?: ""
    val limit = params["limit"]?.toInt() ?: Int.MAX_VALUE
    return docs(design).filter { (it["_id"] as String) >= startKey }.take(limit).map(::row)
  }

  private fun allDocs(exchange: HttpExchange): List<Map<String, Any?>> {
    val keys =
        objectMapper.readValue<Map<String, List<String>>>(exchange.requestBody).getValue("keys")
    val docs = DOCUMENT_DESIGNS.flatMap(::docs).associateBy { it["_id"] as String }
    return keys.map { key -> docs[key]?.let(::row) ?: mapOf("key" to key, "error" to "not_found") }
  }

  /** Designs without a fixture file have no documents. */
  @Synchronized
  private fun docs(design: String): List<Map<String, Any?>> =
      docsByDesign.getOrPut(design) {
        MigrationFixtures.jsonOrNull(design)
            ?.let { objectMapper.readValue<List<Map<String, Any?>>>(it) }
            .orEmpty()
            .sortedBy { it["_id"] as String }
      }

  private fun row(doc: Map<String, Any?>) =
      mapOf("id" to doc["_id"], "key" to doc["_id"], "doc" to doc)

  private fun parameters(query: String?): Map<String, String> =
      query
          .orEmpty()
          .split("&")
          .filter { it.contains("=") }
          .associate {
            val (name, value) = it.split("=", limit = 2)
            name to URLDecoder.decode(value, Charsets.UTF_8)
          }

  private fun respond(exchange: HttpExchange, rows: List<Map<String, Any?>>) {
    val body = objectMapper.writeValueAsBytes(mapOf("rows" to rows))
    exchange.responseHeaders.add("Content-Type", "application/json")
    exchange.sendResponseHeaders(200, body.size.toLong())
    exchange.responseBody.use { it.write(body) }
  }
}
