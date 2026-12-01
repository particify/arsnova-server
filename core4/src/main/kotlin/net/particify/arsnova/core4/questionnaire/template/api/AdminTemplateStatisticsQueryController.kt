/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.template.api

import net.particify.arsnova.core4.questionnaire.content.ContentServiceImpl
import net.particify.arsnova.core4.questionnaire.template.AdminTemplateStats
import net.particify.arsnova.core4.questionnaire.template.TemplateServiceImpl
import org.springframework.graphql.data.method.annotation.QueryMapping
import org.springframework.graphql.data.method.annotation.SchemaMapping
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.stereotype.Controller

@Controller
@PreAuthorize("hasRole('ADMIN')")
@SchemaMapping(typeName = "Query")
class AdminTemplateStatisticsQueryController(
    private val templateService: TemplateServiceImpl,
    private val contentService: ContentServiceImpl,
) {

  /** A template keeps its contents in a room-less questionnaire. */
  @QueryMapping
  fun adminTemplateStats(): AdminTemplateStats {
    return AdminTemplateStats(
        totalCount = templateService.count(),
        contentCount = contentService.countByQuestionnaireRoomIdIsNull(),
        countsByLanguage = templateService.countGroupedByLanguage(),
        countsByLicense = templateService.countGroupedByLicense(),
    )
  }
}
