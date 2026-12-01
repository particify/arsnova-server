/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import com.fasterxml.jackson.annotation.JsonProperty
import java.time.Instant

/**
 * All formats in one class: v3 stores the format-specific fields flat in the document, and each
 * format only reads the ones it owns. A `ContentTemplate` document has the same shape, since v3
 * stores the content of a template unwrapped.
 */
data class Content(
    @field:JsonProperty("_id") override val id: String = "",
    override val creationTimestamp: Instant? = null,
    override val updateTimestamp: Instant? = null,
    val roomId: String? = null,
    val format: String? = null,
    val subject: String? = null,
    val body: String? = null,
    val additionalText: String? = null,
    val abstentionsAllowed: Boolean = false,
    val duration: Int = 0,
    val weight: Int = 1,
    val state: State? = null,
    val templateId: String? = null,
    val groupTemplateId: String? = null,
    val options: List<Option> = listOf(),
    val correctOptionIndexes: List<Int> = listOf(),
    val multiple: Boolean = false,
    val optionTemplate: String? = null,
    val optionCount: Int = 0,
    val assignablePoints: Int = 100,
    val minNumber: Double = 0.0,
    val maxNumber: Double = 0.0,
    val correctNumber: Double? = null,
    val tolerance: Double = 0.0,
    val bannedKeywords: List<String> = listOf(),
    val correctTerms: List<String> = listOf(),
    val maxAnswers: Int = 1,
) : Entity {
  data class State(
      val round: Int = 1,
      val answeringEndTime: Instant? = null,
      val answersPublished: Boolean = false,
  )

  data class Option(val label: String = "")
}
