/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import jakarta.persistence.EntityManager
import jakarta.persistence.PersistenceContext
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import org.hibernate.Session
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder
import org.springframework.boot.http.client.HttpClientSettings
import org.springframework.http.MediaType
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter
import org.springframework.stereotype.Component
import org.springframework.web.client.RestClient
import org.springframework.web.client.RestClientException
import tools.jackson.core.JacksonException
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

const val COUCHDB_RESULT_LIMIT = 200
const val COUCHDB_PROGRESS_INTERVAL = COUCHDB_RESULT_LIMIT * 5

// CouchDB answers a query on a view whose index is not yet built only once it is, which can take
// minutes without a byte being sent.
private val COUCHDB_READ_TIMEOUT = Duration.ofMinutes(10)

@Component
class CouchdbMigrator(
    @PersistenceContext val entityManager: EntityManager,
    private val properties: MigrationProperties,
    requestFactoryBuilder: ClientHttpRequestFactoryBuilder<*>,
    httpClientSettings: HttpClientSettings,
) {
  val logger: Logger = LoggerFactory.getLogger(this::class.java)

  val couchdbClient: RestClient =
      RestClient.builder()
          .requestFactory(
              requestFactoryBuilder.build(httpClientSettings.withReadTimeout(COUCHDB_READ_TIMEOUT)))
          .baseUrl(properties.couchdb.url)
          .defaultHeaders {
            it.setBasicAuth(properties.couchdb.username, properties.couchdb.password)
            it.accept = listOf(MediaType.APPLICATION_JSON)
            it.contentType = MediaType.APPLICATION_JSON
          }
          .build()

  /** Configured like the converter [couchdbClient] reads its responses with. */
  private val documentMapper: JsonMapper = JacksonJsonHttpMessageConverter().mapper

  private var strippedDocuments = 0
  private var skippedDocuments = 0

  /**
   * Migrates every document of [T] with [fn], which returns the entities to persist. With
   * `skip-invalid-documents`, a document whose conversion or [fn] fails with an error of the
   * application is skipped. For it to leave nothing behind, [fn] has to parse and map everything
   * before it writes anything. [onPage] receives the unconverted documents of each page before they
   * are migrated, including those which turn out to be invalid.
   */
  final inline fun <reified T : Entity> migrate(
      noinline onPage: (docs: List<JsonNode>) -> Unit = {},
      noinline fn: (doc: T) -> Any?
  ) = migrate(T::class.java, onPage, fn)

  fun <T : Entity> migrate(
      type: Class<T>,
      onPage: (docs: List<JsonNode>) -> Unit,
      fn: (doc: T) -> Any?
  ) {
    val design = type.simpleName
    var startKey: String? = "\"\""
    var count = 0
    strippedDocuments = 0
    skippedDocuments = 0
    val migrationStart = Instant.now()
    entityManager.unwrap<Session>(Session::class.java).jdbcBatchSize = JDBC_BATCH_SIZE
    while (startKey != null) {
      val rows = queryData(design, startKey).rows
      onPage(rows.take(COUCHDB_RESULT_LIMIT).map { it.doc })
      rows.take(COUCHDB_RESULT_LIMIT).chunked(JDBC_BATCH_SIZE).forEach {
        migrateChunk(type, it, fn)
      }
      count += rows.size.coerceAtMost(COUCHDB_RESULT_LIMIT)
      if (count % COUCHDB_PROGRESS_INTERVAL == 0) {
        logger.info("Migration progress: {} {} documents migrated.", count, design)
      }
      startKey = rows.getOrNull(COUCHDB_RESULT_LIMIT)?.let { "\"" + documentId(it.doc) + "\"" }
    }
    if (strippedDocuments > 0) {
      logger.warn("NUL characters removed from {} {} documents.", strippedDocuments, design)
    }
    if (skippedDocuments > 0) {
      logger.warn("{} {} documents skipped.", skippedDocuments, design)
    }
    logger.info(
        "Migration of {} {} documents completed in {} seconds.",
        count,
        design,
        migrationStart.until(Instant.now(), ChronoUnit.SECONDS))
  }

  private fun <T : Entity> migrateChunk(
      type: Class<T>,
      chunk: List<CouchdbResponse.Row>,
      fn: (doc: T) -> Any?
  ) {
    chunk.forEach { migrateDocument(type, it.doc, fn) }
    val flushStart = Instant.now()
    flush(type.simpleName, chunk)
    entityManager.clear()
    logger.debug("Flush took {} ms.", flushStart.until(Instant.now(), ChronoUnit.MILLIS))
  }

  @Suppress("TooGenericExceptionCaught")
  private fun <T : Entity> migrateDocument(type: Class<T>, node: JsonNode, fn: (doc: T) -> Any?) {
    val id = documentId(node)
    logger.trace("Migrating {} {}...", type.simpleName, id)
    try {
      persist(fn(toDocument(node, type)))
    } catch (e: RuntimeException) {
      if (!properties.skipInvalidDocuments || !MigrationFailures.isSkippable(e)) {
        logger.error("Migration of {} {} failed.", type.simpleName, id)
        throw e
      }
      skippedDocuments++
      logger.warn("{} {} skipped: {}", type.simpleName, id, e.message)
    }
  }

  @Suppress("TooGenericExceptionCaught")
  private fun flush(design: String, chunk: List<CouchdbResponse.Row>) {
    try {
      entityManager.flush()
    } catch (e: RuntimeException) {
      logger.error(
          "Migration of the {} documents {} failed.", design, chunk.map { documentId(it.doc) })
      throw e
    }
  }

  private fun persist(entityOrEntities: Any?) {
    if (entityOrEntities is Iterable<*>) {
      entityOrEntities.forEach(entityManager::persist)
    } else if (entityOrEntities != null) {
      entityManager.persist(entityOrEntities)
    }
  }

  /** The documents with the [ids], in that order. IDs without a document are left out. */
  final inline fun <reified T : Entity> fetchByIds(ids: Collection<String>): List<T> =
      fetchByIds(ids, T::class.java)

  fun <T : Entity> fetchByIds(ids: Collection<String>, type: Class<T>): List<T> =
      fetchDocumentsByIds(ids).map { toDocument(it, type) }

  /** Like [fetchByIds], with the documents left for [toDocument]. */
  fun fetchDocumentsByIds(ids: Collection<String>): List<JsonNode> {
    if (ids.isEmpty()) return listOf()
    val response =
        couchdbClient
            .post()
            .uri { it.path("/_all_docs").queryParam("include_docs", true).build() }
            .body(mapOf("keys" to ids))
            .retrieve()
            .body(CouchdbDocsResponse::class.java)
            ?: throw RestClientException("Empty response to _all_docs")
    return response.rows
        // A deleted document has a row whose document is null.
        .mapNotNull { row -> row.doc?.takeIf { it.isObject } }
  }

  final inline fun <reified T : Entity> toDocument(node: JsonNode): T =
      toDocument(node, T::class.java)

  /**
   * Converts each document on its own, so that one which does not fit the model fails alone and is
   * named. NUL is removed from its strings first, as PostgreSQL rejects it in text and jsonb.
   */
  fun <T : Entity> toDocument(node: JsonNode, type: Class<T>): T {
    if (NulCharacters.strip(node)) {
      strippedDocuments++
      logger.warn("NUL characters removed from {} {}.", type.simpleName, documentId(node))
    }
    return try {
      documentMapper.treeToValue(node, type)
    } catch (e: JacksonException) {
      throw InvalidDocumentException(type.simpleName, documentId(node), e)
    }
  }

  private fun documentId(node: JsonNode): String = node.path("_id").asString()

  private fun queryData(design: String, startKey: String): CouchdbResponse {
    logger.trace(
        "Loading CouchDB data for migration (design: {}, startkey: {})...", design, startKey)
    val queryStart = Instant.now()
    val result =
        try {
          couchdbClient
              .get()
              .uri {
                it.path("/_design/$design/_view/by_id")
                    .queryParam("reduce", false)
                    .queryParam("include_docs", true)
                    .queryParam("startkey", startKey)
                    .queryParam("limit", COUCHDB_RESULT_LIMIT + 1)
                    .build()
              }
              .retrieve()
              .body(CouchdbResponse::class.java)
              ?: throw RestClientException("Empty response to the $design by_id view")
        } catch (e: RestClientException) {
          logger.error("Failed to load {} documents (startkey: {})", design, startKey)
          throw e
        }
    logger.debug("Query took {} ms.", queryStart.until(Instant.now(), ChronoUnit.MILLIS))
    return result
  }
}
