/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.content

data class AdminContentStats(
    val totalCount: Long = 0,
    val countsByType: List<ContentTypeCount> = emptyList(),
)

/** [type] is a content format name, which the GraphQL `ContentType` enum maps by name. */
data class ContentTypeCount(val type: String, val count: Long) {
  companion object {
    /** Maps the rows of a native query selecting the format and its count. */
    fun fromRows(rows: List<Array<Any>>): List<ContentTypeCount> =
        rows.map { ContentTypeCount(it[0] as String, (it[1] as Number).toLong()) }
  }
}
