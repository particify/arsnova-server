/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.questionnaire.api

import net.particify.arsnova.core4.questionnaire.questionnaire.AdminQuestionnaireStats
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnaireServiceImpl
import org.springframework.graphql.data.method.annotation.QueryMapping
import org.springframework.graphql.data.method.annotation.SchemaMapping
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.stereotype.Controller

/** Counts questionnaires in rooms; those holding the contents of templates count as templates. */
@Controller
@PreAuthorize("hasRole('ADMIN')")
@SchemaMapping(typeName = "Query")
class AdminQuestionnaireStatisticsQueryController(
    private val questionnaireService: QuestionnaireServiceImpl,
) {

  @QueryMapping
  fun adminQuestionnaireStats(): AdminQuestionnaireStats {
    return AdminQuestionnaireStats(
        totalCount = questionnaireService.countByRoomIdIsNotNull(),
        publishedCount = questionnaireService.countByRoomIdIsNotNullAndPublishedTrue(),
        fromTemplateCount =
            questionnaireService.countByRoomIdIsNotNullAndSourceTemplateIdIsNotNull(),
        countsByType = questionnaireService.countByRoomIdIsNotNullGroupedByType(),
        countsByPublishingMode =
            questionnaireService.countByRoomIdIsNotNullGroupedByPublishingMode(),
    )
  }
}
