/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import java.time.Instant
import net.particify.arsnova.core4.system.migration.v3.MigrationFixtures.id
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test

class V3ModelTests {
  @Test
  fun shouldParseContentsOfEveryFormat() {
    val contents = MigrationFixtures.load<Content>()
    Assertions.assertEquals(
        setOf(
            "BINARY",
            "CHOICE",
            "FLASHCARD",
            "GRID",
            "NUMERIC",
            "PRIORITIZATION",
            "SCALE",
            "SHORT_ANSWER",
            "SLIDE",
            "SORT",
            "TEXT",
            "WORDCLOUD"),
        contents.mapNotNull { it.format }.toSet())
    val choice = MigrationFixtures.load<Content>(id('d', 1))
    Assertions.assertEquals(listOf("A", "B", "C"), choice.options.map { it.label })
    Assertions.assertEquals(listOf(1), choice.correctOptionIndexes)
    Assertions.assertEquals(Instant.parse("2026-01-01T10:00:00Z"), choice.creationTimestamp)
    Assertions.assertEquals(7, MigrationFixtures.load<Content>(id('d', 4)).optionCount)
    Assertions.assertEquals(3, MigrationFixtures.load<Content>(id('d', 8)).assignablePoints)
    Assertions.assertEquals(
        listOf("spam"), MigrationFixtures.load<Content>(id('d', 9)).bannedKeywords)
  }

  @Test
  fun shouldParseSeriesAndTemplates() {
    val template = MigrationFixtures.load<ContentGroupTemplate>(id('f', 1))
    Assertions.assertEquals("CC-BY-4.0", template.license)
    Assertions.assertEquals(2, template.tagIds.size)
    val contentTemplate =
        MigrationFixtures.loadDesign<Content>("ContentTemplate").single { it.id == id('e', 2) }
    Assertions.assertEquals("WORDCLOUD", contentTemplate.format)
    Assertions.assertEquals(id('f', 2), contentTemplate.groupTemplateId)
    Assertions.assertEquals(" math ", MigrationFixtures.load<TemplateTag>(id('8', 2)).name)
  }
}
