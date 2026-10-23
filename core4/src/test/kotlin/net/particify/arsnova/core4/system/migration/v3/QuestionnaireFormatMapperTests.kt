/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import net.particify.arsnova.core4.questionnaire.answer.AnswerResultState
import net.particify.arsnova.core4.questionnaire.answer.BinaryAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.ChoiceAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.NumericAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.PrioritizationAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.ScaleAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.ShortAnswerAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.SortAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.TextAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.WordcloudAnswerFormatData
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

  private fun answer(number: Int) = MigrationFixtures.load<Answer>(id('9', number))

  private fun mapContent(number: Int) = checkNotNull(mapper.mapContent(content(number)))

  private fun mapAnswer(answerNumber: Int, contentNumber: Int): MappedAnswer {
    val content = content(contentNumber)
    return checkNotNull(mapper.mapAnswer(answer(answerNumber), content, mapContent(contentNumber)))
  }

  @Test
  fun shouldMapChoice() {
    val mapped = mapContent(1)
    Assertions.assertEquals(
        ChoiceContentFormatData(listOf("A", "B", "C"), listOf(1), false), mapped.formatData)
    Assertions.assertEquals(500, mapped.points)
    Assertions.assertNull(mapped.duration)
    val answer = mapAnswer(1, 1)
    Assertions.assertEquals(ChoiceAnswerFormatData(listOf(1)), answer.formatData)
    Assertions.assertEquals(AnswerResultState.CORRECT, answer.result)
    Assertions.assertEquals(500, answer.points)
    Assertions.assertNull(answer.durationMs)
  }

  @Test
  fun shouldMapEmptySelectionAsAbstention() {
    val answer = mapAnswer(4, 1)
    Assertions.assertNull(answer.formatData)
    Assertions.assertEquals(AnswerResultState.ABSTAINED, answer.result)
    Assertions.assertNull(answer.points)
  }

  @Test
  fun shouldMapBinaryIndexesAndRecomputeMissingResult() {
    Assertions.assertEquals(BinaryContentFormatData(true), mapContent(2).formatData)
    val answer = mapAnswer(5, 2)
    Assertions.assertEquals(BinaryAnswerFormatData(true), answer.formatData)
    Assertions.assertEquals(AnswerResultState.CORRECT, answer.result)
  }

  @Test
  fun shouldMapScaleWithFiveOptionsAsNeutral() {
    Assertions.assertEquals(
        ScaleContentFormatData(ScaleContentFormatData.Template.AGREEMENT, true),
        mapContent(3).formatData)
    Assertions.assertEquals(ScaleAnswerFormatData(4), mapAnswer(6, 3).formatData)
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
    val answer = mapAnswer(8, 5)
    Assertions.assertEquals(NumericAnswerFormatData(4.5), answer.formatData)
    Assertions.assertEquals(1200, answer.durationMs)
  }

  @Test
  fun shouldMapText() {
    val mapped = mapContent(6)
    Assertions.assertEquals(TextContentFormatData(true), mapped.formatData)
    Assertions.assertEquals(0, mapped.points)
    val answer = mapAnswer(9, 6)
    Assertions.assertEquals(TextAnswerFormatData("hello"), answer.formatData)
    Assertions.assertTrue(answer.hidden)
    Assertions.assertEquals(AnswerResultState.ABSTAINED, mapAnswer(10, 6).result)
  }

  @Test
  fun shouldStoreSortOptionsShuffledByContentAndRemapAnswers() {
    val mapped = mapContent(7)
    val formatData = mapped.formatData as SortContentFormatData
    Assertions.assertEquals(listOf("Z", "X", "Y"), formatData.correctlyOrderedOptions())
    Assertions.assertNotEquals(listOf("X", "Y", "Z"), formatData.options)
    Assertions.assertEquals(mapped, mapContent(7))
    val answer = mapAnswer(11, 7)
    Assertions.assertEquals(SortAnswerFormatData(formatData.correctOrder!!), answer.formatData)
    Assertions.assertEquals(
        AnswerResultState.CORRECT, formatData.evaluateAnswer(answer.formatData!!))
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
    Assertions.assertEquals(
        PrioritizationAnswerFormatData(listOf(34, 33, 33)), mapAnswer(12, 8).formatData)
  }

  @Test
  fun shouldRescaleByLargestRemainder() {
    Assertions.assertEquals(
        listOf(30, 30, 40), QuestionnaireFormatMapper.rescaleToAssignablePoints(listOf(3, 3, 4)))
    Assertions.assertEquals(
        listOf(17, 17, 33, 33),
        QuestionnaireFormatMapper.rescaleToAssignablePoints(listOf(1, 1, 2, 2)))
    Assertions.assertEquals(
        listOf(0, 0), QuestionnaireFormatMapper.rescaleToAssignablePoints(listOf(0, 0)))
  }

  @Test
  fun shouldKeepBudgetOfOneHundred() {
    val content = content(8).copy(assignablePoints = 100)
    val mapped = checkNotNull(mapper.mapContent(content))
    val answer = answer(12).copy(assignedPoints = listOf(50, 25, 25))
    Assertions.assertEquals(
        PrioritizationAnswerFormatData(listOf(50, 25, 25)),
        mapper.mapAnswer(answer, content, mapped)?.formatData)
  }

  @Test
  fun shouldRescaleAnswerWhoseSumIsNotTheBudget() {
    val content = content(8).copy(assignablePoints = 100)
    val mapped = checkNotNull(mapper.mapContent(content))
    val answer = answer(12).copy(assignedPoints = listOf(100, 60, 40))
    Assertions.assertEquals(
        PrioritizationAnswerFormatData(listOf(50, 30, 20)),
        mapper.mapAnswer(answer, content, mapped)?.formatData)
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
    val answer = mapAnswer(13, 9)
    Assertions.assertEquals(ShortAnswerAnswerFormatData("paris"), answer.formatData)
    Assertions.assertEquals(AnswerResultState.CORRECT, answer.result)
  }

  @Test
  fun shouldMapWordcloudWithBannedKeywords() {
    val formatData = mapContent(10).formatData as WordcloudContentFormatData
    Assertions.assertEquals(3, formatData.maxAnswers)
    Assertions.assertEquals(listOf("foo"), formatData.bannedKeywords)
    Assertions.assertEquals(
        WordcloudAnswerFormatData(listOf("a", "b")), mapAnswer(14, 10).formatData)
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
  fun shouldDropAnswerToContentWhichTakesNone() {
    val slide = content(13)
    Assertions.assertNull(mapper.mapAnswer(answer(1), slide, mapContent(13)))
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
