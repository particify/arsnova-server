/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URLDecoder
import tools.jackson.module.kotlin.readValue

private const val HTTP_INTERNAL_SERVER_ERROR = 500

/** The documents `_all_docs` is asked for. */
private val DOCUMENT_DESIGNS = listOf("Content", "ContentGroupTemplate", "ContentTemplate")

private const val ANSWER_QUERIES = "/_design/Answer/_view/by_contentid_creatorid_round/queries"

/**
 * Answers the CouchDB requests of the migration from [MigrationFixtures]: the `by_id` views, the
 * `queries` endpoint of the answer view and `_all_docs` by keys. Other views have no rows. It also
 * stands in for the room access of the authorization service, from the `RoomAccess` fixture.
 */
class CouchdbStub : AutoCloseable {
  private val objectMapper = MigrationFixtures.objectMapper
  private val docsByDesign = mutableMapOf<String, List<Map<String, Any?>>>()
  private val failures = mutableSetOf<Pair<String, String>>()
  private var emptyAllDocs = false
  private val answerFailures = mutableSetOf<String>()

  private val server: HttpServer =
      HttpServer.create(InetSocketAddress("localhost", 0), 0).apply {
        createContext("/") { exchange ->
          when {
            consumeFailure(exchange) -> fail(exchange)
            isEmpty(exchange) -> respondEmpty(exchange)
            else -> body(exchange)?.let { respond(exchange, it) } ?: fail(exchange)
          }
        }
        start()
      }

  val url: String
    get() = "http://localhost:${server.address.port}/arsnova3"

  val roomAccessUrl: String
    get() = "http://localhost:${server.address.port}/roomaccess"

  override fun close() = server.stop(0)

  @Synchronized
  fun addDocuments(design: String, documents: List<Map<String, Any?>>) {
    docsByDesign[design] = (docs(design) + documents).sortedBy { it["_id"] as String }
  }

  @Synchronized
  fun removeDocuments(design: String, ids: Collection<String>) {
    docsByDesign[design] = docs(design).filter { it["_id"] !in ids }
  }

  /** In the order the `by_id` view returns them. */
  @Synchronized fun ids(design: String): List<String> = docs(design).map { it["_id"] as String }

  /** Fails the next `by_id` request of [design] for the page which starts at [startKey]. */
  @Synchronized
  fun failOnce(design: String, startKey: String) {
    failures.add(design to startKey)
  }

  /** Answers `_all_docs` successfully, but without a body, while [empty] is set. */
  @Synchronized
  fun emptyAllDocs(empty: Boolean) {
    emptyAllDocs = empty
  }

  @Synchronized
  private fun isEmpty(exchange: HttpExchange): Boolean =
      emptyAllDocs && exchange.requestURI.path.removePrefix("/arsnova3") == "/_all_docs"

  /** Fails the next answer query request which asks for the answers to [contentId]. */
  @Synchronized
  fun failAnswersOnce(contentId: String) {
    answerFailures.add(contentId)
  }

  @Synchronized
  private fun consumeAnswerFailure(queries: List<Map<String, Any?>>): Boolean =
      queries.any { answerFailures.remove((it.getValue("startkey") as List<*>).first()) }

  @Synchronized
  private fun consumeFailure(exchange: HttpExchange): Boolean {
    val path = exchange.requestURI.path.removePrefix("/arsnova3")
    if (!path.endsWith("/_view/by_id")) return false
    val startKey =
        parameters(exchange.requestURI.rawQuery)["startkey"]?.let {
          objectMapper.readValue<String>(it)
        }
    return failures.remove(path.split("/")[2] to startKey.orEmpty())
  }

  /** Null for a request which is to fail. */
  private fun body(exchange: HttpExchange): Any? {
    val path = exchange.requestURI.path.removePrefix("/arsnova3")
    val params = parameters(exchange.requestURI.rawQuery)
    return when {
      path.startsWith("/roomaccess/by-room/") -> roomAccess(path.substringAfterLast("/"))
      path == ANSWER_QUERIES -> answerQueries(exchange)?.let { mapOf("results" to it) }
      path == "/_all_docs" -> mapOf("rows" to allDocs(exchange))
      path.endsWith("/_view/by_id") -> mapOf("rows" to byId(path.split("/")[2], params))
      else -> mapOf("rows" to listOf<Any>())
    }
  }

  private fun byId(design: String, params: Map<String, String>): List<Map<String, Any?>> {
    val startKey = params["startkey"]?.let { objectMapper.readValue<String>(it) } ?: ""
    val limit = params["limit"]?.toInt() ?: Int.MAX_VALUE
    return docs(design).filter { (it["_id"] as String) >= startKey }.take(limit).map(::row)
  }

  private fun roomAccess(roomId: String): List<Map<String, Any?>> =
      MigrationFixtures.jsonOrNull("RoomAccess")
          ?.let { objectMapper.readValue<List<Map<String, Any?>>>(it) }
          .orEmpty()
          .filter { it["roomId"] == roomId }

  private fun answerQueries(exchange: HttpExchange): List<Map<String, Any?>>? {
    val queries =
        objectMapper
            .readValue<Map<String, List<Map<String, Any?>>>>(exchange.requestBody)
            .getValue("queries")
    if (consumeAnswerFailure(queries)) return null
    return queries.map { mapOf("rows" to answers(it)) }
  }

  /**
   * The rows of the answers to the content the `startkey` starts with, from the `startkey` and
   * `startkey_docid` on, in the order of the view.
   */
  private fun answers(query: Map<String, Any?>): List<Map<String, Any?>> {
    val startKey = query.getValue("startkey") as List<*>
    val start =
        if (startKey.size == 1) null
        else
            AnswerKey(
                startKey[1] as String?,
                (startKey[2] as Number?)?.toInt(),
                query["startkey_docid"] as String? ?: "")
    return docs("Answer")
        .filter { it["contentId"] == startKey.first() }
        .map { AnswerKey.of(it) to it }
        .sortedWith { a, b -> AnswerKey.ORDER.compare(a.first, b.first) }
        .filter { start == null || AnswerKey.ORDER.compare(it.first, start) >= 0 }
        .take((query["limit"] as Number?)?.toInt() ?: Int.MAX_VALUE)
        .map { (key, doc) ->
          mapOf(
              "id" to key.id,
              "key" to listOf(doc["contentId"], key.creatorId, key.round),
              "doc" to doc)
        }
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

  /** The answer view's key after the content ID, then the document ID, which orders equal keys. */
  private data class AnswerKey(val creatorId: String?, val round: Int?, val id: String) {
    companion object {
      val ORDER: Comparator<AnswerKey> =
          compareBy<AnswerKey, String?>(nullsFirst<String>()) { it.creatorId }
              .thenBy(nullsFirst<Int>()) { it.round }
              .thenBy { it.id }

      fun of(doc: Map<String, Any?>) =
          AnswerKey(
              doc["creatorId"] as String?, (doc["round"] as Number?)?.toInt(), doc["_id"] as String)
    }
  }

  private fun fail(exchange: HttpExchange) {
    exchange.sendResponseHeaders(HTTP_INTERNAL_SERVER_ERROR, -1)
    exchange.close()
  }

  private fun respondEmpty(exchange: HttpExchange) {
    exchange.responseHeaders.add("Content-Type", "application/json")
    exchange.sendResponseHeaders(200, -1)
    exchange.close()
  }

  private fun respond(exchange: HttpExchange, body: Any) {
    val bytes = objectMapper.writeValueAsBytes(body)
    exchange.responseHeaders.add("Content-Type", "application/json")
    exchange.sendResponseHeaders(200, bytes.size.toLong())
    exchange.responseBody.use { it.write(bytes) }
  }
}
