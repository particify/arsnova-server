/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import tools.jackson.databind.JsonNode

/** A response of `_all_docs`, whose rows carry no document for an ID which has none. */
data class CouchdbDocsResponse(val rows: List<Row>) {
  data class Row(val doc: JsonNode? = null)
}
