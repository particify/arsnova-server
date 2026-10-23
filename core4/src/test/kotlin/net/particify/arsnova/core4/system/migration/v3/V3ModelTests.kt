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
    Assertions.assertEquals(2, choice.state?.round)
    Assertions.assertEquals(Instant.parse("2026-01-01T10:00:00Z"), choice.creationTimestamp)
    Assertions.assertEquals(7, MigrationFixtures.load<Content>(id('d', 4)).optionCount)
    Assertions.assertEquals(3, MigrationFixtures.load<Content>(id('d', 8)).assignablePoints)
    Assertions.assertEquals(
        listOf("spam"), MigrationFixtures.load<Content>(id('d', 9)).bannedKeywords)
  }

  @Test
  fun shouldParseAnswersOfEveryFormat() {
    val answers = MigrationFixtures.load<Answer>().associateBy { it.id }
    Assertions.assertEquals(listOf(1), answers.getValue(id('9', 1)).selectedChoiceIndexes)
    Assertions.assertEquals(4.5, answers.getValue(id('9', 8)).selectedNumber)
    Assertions.assertEquals("hello", answers.getValue(id('9', 9)).body)
    Assertions.assertTrue(answers.getValue(id('9', 9)).hidden)
    Assertions.assertNull(answers.getValue(id('9', 10)).body)
    Assertions.assertEquals(listOf(1, 1, 1), answers.getValue(id('9', 12)).assignedPoints)
    Assertions.assertEquals("paris", answers.getValue(id('9', 13)).text)
    Assertions.assertEquals(listOf("a", "b"), answers.getValue(id('9', 14)).texts)
    Assertions.assertNull(answers.getValue(id('9', 5)).result)
    Assertions.assertNull(answers.getValue(id('9', 16)).creatorId)
  }

  @Test
  fun shouldParseSeriesAndTemplates() {
    val group = MigrationFixtures.load<ContentGroup>(id('c', 2))
    Assertions.assertEquals("LIVE", group.publishingMode)
    Assertions.assertEquals(1, group.publishingIndex)
    Assertions.assertFalse(group.correctOptionsPublished)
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
