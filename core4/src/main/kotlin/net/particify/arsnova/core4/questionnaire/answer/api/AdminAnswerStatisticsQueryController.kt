/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.answer.api

import net.particify.arsnova.core4.questionnaire.answer.AdminAnswerStats
import net.particify.arsnova.core4.questionnaire.answer.AnswerServiceImpl
import net.particify.arsnova.core4.questionnaire.content.ContentTypeCount
import org.springframework.graphql.data.method.annotation.QueryMapping
import org.springframework.graphql.data.method.annotation.SchemaMapping
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.stereotype.Controller

@Controller
@PreAuthorize("hasRole('ADMIN')")
@SchemaMapping(typeName = "Query")
class AdminAnswerStatisticsQueryController(
    private val answerService: AnswerServiceImpl,
) {

  @QueryMapping
  fun adminAnswerStats(): AdminAnswerStats {
    return AdminAnswerStats(
        totalCount = answerService.count(),
        countsByType = ContentTypeCount.fromRows(answerService.countGroupedByContentFormat()),
    )
  }
}
