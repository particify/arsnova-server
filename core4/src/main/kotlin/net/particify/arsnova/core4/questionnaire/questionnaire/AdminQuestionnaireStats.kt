/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.questionnaire

data class AdminQuestionnaireStats(
    val totalCount: Long = 0,
    val publishedCount: Long = 0,
    val fromTemplateCount: Long = 0,
    val countsByType: List<QuestionnaireTypeCount> = emptyList(),
    val countsByPublishingMode: List<QuestionnairePublishingModeCount> = emptyList(),
)

data class QuestionnaireTypeCount(val type: QuestionnaireType, val count: Long)

data class QuestionnairePublishingModeCount(val mode: QuestionnairePublishingMode, val count: Long)
