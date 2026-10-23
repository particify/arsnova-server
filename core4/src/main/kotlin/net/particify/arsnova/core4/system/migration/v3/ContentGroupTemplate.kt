/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import com.fasterxml.jackson.annotation.JsonProperty
import java.time.Instant
import net.particify.arsnova.core4.questionnaire.content.TemplateCredit

data class ContentGroupTemplate(
    @field:JsonProperty("_id") override val id: String,
    override val creationTimestamp: Instant?,
    override val updateTimestamp: Instant?,
    val name: String = "",
    val groupType: String? = null,
    val description: String? = null,
    val language: String? = null,
    val license: String? = null,
    val attribution: String? = null,
    val aiGenerated: Boolean = false,
    val published: Boolean = false,
    val creatorId: String? = null,
    val templateIds: List<String> = listOf(),
    val tagIds: List<String> = listOf(),
) : Entity {
  fun templateAttribution() = TemplateCredit(UuidHelper.stringToUuid(id)!!, license, attribution)
}
