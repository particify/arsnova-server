/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import com.fasterxml.jackson.annotation.JsonProperty
import java.time.Instant

data class Answer(
    @field:JsonProperty("_id") override val id: String,
    override val creationTimestamp: Instant?,
    override val updateTimestamp: Instant?,
    val contentId: String? = null,
    val creatorId: String? = null,
    val format: String? = null,
    val round: Int = 1,
    val result: String? = null,
    val points: Int = 0,
    val durationMs: Int = 0,
    val hidden: Boolean = false,
    val selectedChoiceIndexes: List<Int> = listOf(),
    val selectedNumber: Double? = null,
    val assignedPoints: List<Int> = listOf(),
    val body: String? = null,
    val text: String? = null,
    val texts: List<String> = listOf(),
) : Entity
