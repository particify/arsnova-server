/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import tools.jackson.databind.JsonNode
import tools.jackson.databind.node.ArrayNode
import tools.jackson.databind.node.ObjectNode
import tools.jackson.databind.node.StringNode

private const val NUL = "\u0000"

/** v3 stored NUL in strings, which PostgreSQL rejects in both text and jsonb. */
object NulCharacters {
  /** Removes NUL from every string within [node]. Returns whether there was any. */
  fun strip(node: JsonNode): Boolean =
      when (node) {
        is ObjectNode ->
            node
                .properties()
                .toList()
                .map { (name, child) -> strip(child) { node.replace(name, it) } }
                .any { it }
        is ArrayNode ->
            (0 until node.size())
                .map { index -> strip(node.get(index)) { node.set(index, it) } }
                .any { it }
        else -> false
      }

  private fun strip(child: JsonNode, replace: (JsonNode) -> Unit): Boolean {
    if (child !is StringNode) return strip(child)
    val text = child.asString()
    if (!text.contains(NUL)) return false
    replace(StringNode.valueOf(text.replace(NUL, "")))
    return true
  }
}
