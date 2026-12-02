/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.content.api

import net.particify.arsnova.core4.questionnaire.content.AdminContentStats
import net.particify.arsnova.core4.questionnaire.content.ContentServiceImpl
import net.particify.arsnova.core4.questionnaire.content.ContentTypeCount
import org.springframework.graphql.data.method.annotation.QueryMapping
import org.springframework.graphql.data.method.annotation.SchemaMapping
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.stereotype.Controller

/**
 * Counts the contents of questionnaires in rooms; those of templates count as template contents.
 */
@Controller
@PreAuthorize("hasRole('ADMIN')")
@SchemaMapping(typeName = "Query")
class AdminContentStatisticsQueryController(
    private val contentService: ContentServiceImpl,
) {

  @QueryMapping
  fun adminContentStats(): AdminContentStats {
    return AdminContentStats(
        totalCount = contentService.countByQuestionnaireRoomIdIsNotNull(),
        countsByType =
            ContentTypeCount.fromRows(
                contentService.countByQuestionnaireRoomIdIsNotNullGroupedByFormat()),
    )
  }
}
