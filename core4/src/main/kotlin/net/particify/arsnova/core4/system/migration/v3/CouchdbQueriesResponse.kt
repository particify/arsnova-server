/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

/** A response of a view's `queries` endpoint, with one result per query, in their order. */
data class CouchdbQueriesResponse<T : Entity>(val results: List<CouchdbResponse<T>>)
