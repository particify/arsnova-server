/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import com.fasterxml.jackson.annotation.JsonProperty
import java.time.Instant

data class ContentGroup(
    @field:JsonProperty("_id") override val id: String,
    override val creationTimestamp: Instant?,
    override val updateTimestamp: Instant?,
    val roomId: String,
    val name: String = "",
    val groupType: String? = null,
    val contentIds: List<String> = listOf(),
    val published: Boolean = false,
    val publishingMode: String? = null,
    val publishingIndex: Int = 0,
    val statisticsPublished: Boolean = true,
    val correctOptionsPublished: Boolean = true,
    val leaderboardEnabled: Boolean? = null,
    val templateId: String? = null,
) : Entity
