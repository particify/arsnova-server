/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.template

import net.particify.arsnova.core4.license.License

data class AdminTemplateStats(
    val totalCount: Long = 0,
    val contentCount: Long = 0,
    val countsByLanguage: List<TemplateLanguageCount> = emptyList(),
    val countsByLicense: List<TemplateLicenseCount> = emptyList(),
)

data class TemplateLanguageCount(val language: String, val count: Long)

/** A null [license] counts the templates without one, which only unpublished ones may be. */
data class TemplateLicenseCount(val license: License?, val count: Long)
