/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import com.fasterxml.jackson.annotation.JsonProperty
import java.time.Instant

data class RoomUserAlias(
    @field:JsonProperty("_id") override val id: String,
    override val creationTimestamp: Instant?,
    override val updateTimestamp: Instant?,
    val roomId: String,
    val userId: String,
    val alias: String? = null,
    val seed: Int = 0,
) : Entity
