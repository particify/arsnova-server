/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.answer

import net.particify.arsnova.core4.questionnaire.content.ContentTypeCount

data class AdminAnswerStats(
    val totalCount: Long = 0,
    val countsByType: List<ContentTypeCount> = emptyList(),
)
