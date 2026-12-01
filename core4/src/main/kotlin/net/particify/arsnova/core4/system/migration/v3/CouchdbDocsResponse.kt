/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

/** A response of `_all_docs`, whose rows carry no document for an ID which has none. */
data class CouchdbDocsResponse<T : Entity>(val rows: List<Row<T>>) {
  data class Row<T>(val doc: T? = null)
}
