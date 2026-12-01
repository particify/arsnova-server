/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

/** A response of a view, whose rows carry the [Row.key] and [Row.id] a following page starts at. */
data class CouchdbResponse<T : Entity>(val rows: List<Row<T>>) {
  data class Row<T>(val doc: T, val id: String? = null, val key: Any? = null)
}
