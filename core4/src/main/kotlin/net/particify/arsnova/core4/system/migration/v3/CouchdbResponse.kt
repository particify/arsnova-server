/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import tools.jackson.databind.JsonNode

/**
 * A response of a view, whose rows carry the [Row.key] and [Row.id] a following page starts at. The
 * documents are converted one by one, see [CouchdbMigrator.toDocument].
 */
data class CouchdbResponse(val rows: List<Row>) {
  data class Row(val doc: JsonNode, val id: String? = null, val key: Any? = null)
}
