/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import net.particify.arsnova.core4.questionnaire.content.BinaryContentFormatData
import net.particify.arsnova.core4.questionnaire.content.ChoiceContentFormatData
import net.particify.arsnova.core4.questionnaire.content.FlashcardContentFormatData
import net.particify.arsnova.core4.questionnaire.content.NumericContentFormatData
import net.particify.arsnova.core4.questionnaire.content.PrioritizationContentFormatData
import net.particify.arsnova.core4.questionnaire.content.ScaleContentFormatData
import net.particify.arsnova.core4.questionnaire.content.ShortAnswerContentFormatData
import net.particify.arsnova.core4.questionnaire.content.SlideContentFormatData
import net.particify.arsnova.core4.questionnaire.content.SortContentFormatData
import net.particify.arsnova.core4.questionnaire.content.TextContentFormatData
import net.particify.arsnova.core4.questionnaire.content.WordcloudContentFormatData
import net.particify.arsnova.core4.system.migration.v3.MigrationFixtures.id
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test

class QuestionnaireFormatMapperTests {
  private val mapper = QuestionnaireFormatMapper()

  private fun content(number: Int) = MigrationFixtures.load<Content>(id('d', number))

  private fun mapContent(number: Int) = checkNotNull(mapper.mapContent(content(number)))

  @Test
  fun shouldMapChoice() {
    val mapped = mapContent(1)
    Assertions.assertEquals(
        ChoiceContentFormatData(listOf("A", "B", "C"), listOf(1), false), mapped.formatData)
    Assertions.assertEquals(500, mapped.points)
    Assertions.assertNull(mapped.duration)
  }

  @Test
  fun shouldMapBinaryIndexesAndRecomputeMissingResult() {
    Assertions.assertEquals(BinaryContentFormatData(true), mapContent(2).formatData)
  }

  @Test
  fun shouldMapScaleWithFiveOptionsAsNeutral() {
    Assertions.assertEquals(
        ScaleContentFormatData(ScaleContentFormatData.Template.AGREEMENT, true),
        mapContent(3).formatData)
    Assertions.assertEquals(
        ScaleContentFormatData(ScaleContentFormatData.Template.AGREEMENT, false),
        mapper.mapContent(content(3).copy(optionCount = 4))?.formatData)
  }

  @Test
  fun shouldSkipScaleWithOtherOptionCount() {
    Assertions.assertNull(mapper.mapContent(content(4)))
    Assertions.assertNull(mapper.mapContent(content(3).copy(optionTemplate = "UNKNOWN")))
  }

  @Test
  fun shouldMapNumericWithDurationAndWeight() {
    val mapped = mapContent(5)
    Assertions.assertEquals(NumericContentFormatData(0.0, 10.0, 5.0, 1.0), mapped.formatData)
    Assertions.assertEquals(30, mapped.duration)
    Assertions.assertEquals(1000, mapped.points)
  }

  @Test
  fun shouldMapText() {
    val mapped = mapContent(6)
    Assertions.assertEquals(TextContentFormatData(true), mapped.formatData)
    Assertions.assertEquals(0, mapped.points)
  }

  @Test
  fun shouldStoreSortOptionsShuffledByContentAndRemapAnswers() {
    val mapped = mapContent(7)
    val formatData = mapped.formatData as SortContentFormatData
    Assertions.assertEquals(listOf("Z", "X", "Y"), formatData.correctlyOrderedOptions())
    Assertions.assertNotEquals(listOf("X", "Y", "Z"), formatData.options)
    Assertions.assertEquals(mapped, mapContent(7))
  }

  @Test
  fun shouldResetSortOrderWhichIsNoPermutation() {
    val mapped = mapper.mapContent(content(7).copy(correctOptionIndexes = listOf(0, 0, 1)))
    val formatData = mapped?.formatData as SortContentFormatData
    Assertions.assertEquals(listOf("X", "Y", "Z"), formatData.correctlyOrderedOptions())
  }

  @Test
  fun shouldRescalePrioritizationToTheV4Budget() {
    Assertions.assertEquals(
        PrioritizationContentFormatData(listOf("P", "Q", "R")), mapContent(8).formatData)
  }

  @Test
  fun shouldCountDroppedTexts() {
    val counting = QuestionnaireFormatMapper()
    counting.mapContent(content(1))
    counting.mapContent(content(13))
    Assertions.assertEquals(1, counting.droppedSubjects)
    Assertions.assertEquals(1, counting.droppedAdditionalTexts)
  }

  @Test
  fun shouldMapShortAnswerWithBannedKeywords() {
    val formatData = mapContent(9).formatData as ShortAnswerContentFormatData
    Assertions.assertEquals(listOf("Paris"), formatData.correctTerms)
    Assertions.assertEquals(listOf("spam"), formatData.bannedKeywords)
  }

  @Test
  fun shouldMapWordcloudWithBannedKeywords() {
    val formatData = mapContent(10).formatData as WordcloudContentFormatData
    Assertions.assertEquals(3, formatData.maxAnswers)
    Assertions.assertEquals(listOf("foo"), formatData.bannedKeywords)
  }

  @Test
  fun shouldMapFlashcardBack() {
    Assertions.assertEquals(FlashcardContentFormatData("Back side"), mapContent(11).formatData)
    val long = mapper.mapContent(content(11).copy(additionalText = "x".repeat(2001)))
    Assertions.assertEquals(FlashcardContentFormatData("x".repeat(2000)), long?.formatData)
  }

  @Test
  fun shouldSkipFlashcardWithBlankBack() {
    Assertions.assertNull(mapper.mapContent(content(12)))
  }

  @Test
  fun shouldDropAdditionalTextOfOtherFormats() {
    val mapped = mapContent(13)
    Assertions.assertTrue(mapped.formatData is SlideContentFormatData)
    Assertions.assertEquals(content(13).body, mapped.body)
  }

  @Test
  fun shouldSkipGridAndUnknownFormats() {
    Assertions.assertNull(mapper.mapContent(content(14)))
    Assertions.assertNull(mapper.mapContent(content(14).copy(format = "PIN")))
  }

  @Test
  fun shouldTruncateBodyAndClampSettings() {
    val content = content(1).copy(body = "b".repeat(2100), weight = 9, duration = 5000)
    val mapped = checkNotNull(mapper.mapContent(content))
    Assertions.assertEquals(2000, mapped.body.length)
    Assertions.assertEquals(5, mapped.weight)
    Assertions.assertEquals(3600, mapped.duration)
    Assertions.assertEquals(2500, mapped.points)
  }

  @Test
  fun shouldKeepInvalidFormatData() {
    val content =
        content(1).copy(options = listOf(Content.Option("Only")), correctOptionIndexes = listOf())
    Assertions.assertEquals(
        ChoiceContentFormatData(listOf("Only"), listOf(), false),
        mapper.mapContent(content)?.formatData)
  }
}
