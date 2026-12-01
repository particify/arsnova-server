/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.template

import java.util.UUID
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Query
import org.springframework.data.querydsl.QuerydslPredicateExecutor

interface TemplateRepository : JpaRepository<Template, UUID>, QuerydslPredicateExecutor<Template> {
  fun findByAuditMetadataCreatedByAndPublishedFalse(createdBy: UUID): List<Template>

  @Query(
      "SELECT new net.particify.arsnova.core4.questionnaire.template.TemplateLanguageCount(" +
          "t.language, COUNT(t)) FROM Template t GROUP BY t.language ORDER BY t.language")
  fun countGroupedByLanguage(): List<TemplateLanguageCount>

  @Query(
      "SELECT new net.particify.arsnova.core4.questionnaire.template.TemplateLicenseCount(" +
          "l, COUNT(t)) FROM Template t LEFT JOIN t.license l GROUP BY l " +
          "ORDER BY l.position NULLS LAST")
  fun countGroupedByLicense(): List<TemplateLicenseCount>
}
