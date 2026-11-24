/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.round

import java.util.Optional
import java.util.UUID
import net.particify.arsnova.core4.questionnaire.answer.Answer
import net.particify.arsnova.core4.questionnaire.answer.AnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.AnswerServiceImpl
import net.particify.arsnova.core4.questionnaire.answer.BinaryAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.ChoiceAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.NumericAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.PrioritizationAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.ScaleAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.ShortAnswerAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.SortAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.WordcloudAnswerFormatData
import net.particify.arsnova.core4.questionnaire.content.BinaryContentFormatData
import net.particify.arsnova.core4.questionnaire.content.ChoiceContentFormatData
import net.particify.arsnova.core4.questionnaire.content.Content
import net.particify.arsnova.core4.questionnaire.content.ContentFormatData
import net.particify.arsnova.core4.questionnaire.content.ContentPermissionEvaluator
import net.particify.arsnova.core4.questionnaire.content.ContentRepository
import net.particify.arsnova.core4.questionnaire.content.NumericContentFormatData
import net.particify.arsnova.core4.questionnaire.content.PrioritizationContentFormatData
import net.particify.arsnova.core4.questionnaire.content.ScaleContentFormatData
import net.particify.arsnova.core4.questionnaire.content.ShortAnswerContentFormatData
import net.particify.arsnova.core4.questionnaire.content.SolutionVisibility
import net.particify.arsnova.core4.questionnaire.content.SortContentFormatData
import net.particify.arsnova.core4.questionnaire.content.WordcloudContentFormatData
import net.particify.arsnova.core4.questionnaire.exception.ContentFormatDataInvalidException
import net.particify.arsnova.core4.questionnaire.exception.RoundNotFoundException
import net.particify.arsnova.core4.questionnaire.questionnaire.Questionnaire
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.security.access.PermissionEvaluator
import org.springframework.security.authentication.TestingAuthenticationToken

private val ROUND_ID = UUID.randomUUID()
private val CONTENT_ID = UUID.randomUUID()
private val ROOM_ID = UUID.randomUUID()

class RoundStatsServiceImplTest {
  private val roundServiceImpl = Mockito.mock(RoundServiceImpl::class.java)
  private val answerServiceImpl = Mockito.mock(AnswerServiceImpl::class.java)
  private val permissionEvaluator = Mockito.mock(PermissionEvaluator::class.java)
  private val roundStatsService =
      RoundStatsServiceImpl(
          roundServiceImpl,
          answerServiceImpl,
          SolutionVisibility(
              permissionEvaluator,
              ContentPermissionEvaluator(Mockito.mock(ContentRepository::class.java))))
  private val reader = TestingAuthenticationToken("user", null, "ROLE_USER")

  private fun givenRound(
      formatData: ContentFormatData,
      vararg answers: AnswerFormatData?,
      correctOptionsPublished: Boolean? = true
  ) {
    val questionnaire =
        Questionnaire(roomId = ROOM_ID, correctOptionsPublished = correctOptionsPublished)
    val content = Content(id = CONTENT_ID, questionnaire = questionnaire, formatData = formatData)
    val round = Round(id = ROUND_ID, content = content)
    Mockito.`when`(roundServiceImpl.findById(ROUND_ID)).thenReturn(Optional.of(round))
    val stored = answers.map { Answer(formatData = it) }
    Mockito.`when`(answerServiceImpl.findByRoundId(ROUND_ID)).thenReturn(stored)
    Mockito.`when`(answerServiceImpl.findByRoundIdAndHiddenFalseOrderByIdAsc(ROUND_ID))
        .thenReturn(stored.filter { !it.hidden })
  }

  private fun choiceStats(vararg answers: AnswerFormatData?): List<Int> {
    givenRound(ChoiceContentFormatData(listOf("A", "B", "C"), null, true), *answers)
    return roundStatsService.getChoiceRoundStatsByRoundId(ROUND_ID).selectionCounts
  }

  private fun wordcloudStats(
      bannedKeywords: List<String>,
      vararg words: List<String>
  ): List<Pair<String, Int>> {
    val formatData = WordcloudContentFormatData()
    bannedKeywords.forEach { formatData.addBannedKeyword(it) }
    givenRound(formatData, *words.map { WordcloudAnswerFormatData(it) }.toTypedArray())
    val stats = roundStatsService.getWordcloudRoundStatsByRoundId(ROUND_ID)
    return stats.words.zip(stats.counts)
  }

  @Test
  fun shouldCountSelectionsPerOptionIncludingUnselectedOnes() {
    Assertions.assertEquals(
        listOf(2, 0, 1),
        choiceStats(ChoiceAnswerFormatData(listOf(0, 2)), ChoiceAnswerFormatData(listOf(0))))
  }

  @Test
  fun shouldIgnoreAbstentionsAndIndexesOutsideTheOptions() {
    Assertions.assertEquals(
        listOf(0, 1, 0),
        choiceStats(null, ChoiceAnswerFormatData(listOf(1, 3, -1)), WordcloudAnswerFormatData()))
  }

  @Test
  fun shouldCountEveryOptionAsZeroWithoutAnswers() {
    Assertions.assertEquals(listOf(0, 0, 0), choiceStats())
  }

  @Test
  fun shouldLeaveHiddenAnswersOutOfChoiceCounts() {
    givenRound(ChoiceContentFormatData(listOf("A", "B", "C"), null, true))
    val visible = Answer(formatData = ChoiceAnswerFormatData(listOf(0)))
    val hidden = Answer(formatData = ChoiceAnswerFormatData(listOf(0, 1)), hidden = true)
    Mockito.`when`(answerServiceImpl.findByRoundId(ROUND_ID)).thenReturn(listOf(visible, hidden))
    Mockito.`when`(answerServiceImpl.findByRoundIdAndHiddenFalseOrderByIdAsc(ROUND_ID))
        .thenReturn(listOf(visible))

    Assertions.assertEquals(
        listOf(1, 0, 0), roundStatsService.getChoiceRoundStatsByRoundId(ROUND_ID).selectionCounts)
  }

  @Test
  fun shouldMergeWordVariantsDifferingInCaseOrPunctuation() {
    Assertions.assertEquals(
        listOf("Kotlin" to 4),
        wordcloudStats(
            listOf(), listOf("Kotlin"), listOf("kotlin!"), listOf("Kotlin"), listOf(" KOTLIN ")))
  }

  @Test
  fun shouldSortWordsByDescendingCount() {
    Assertions.assertEquals(
        listOf("b" to 3, "a" to 2, "c" to 1),
        wordcloudStats(listOf(), listOf("a", "b"), listOf("c", "b"), listOf("b", "a")))
  }

  @Test
  fun shouldDropBlankAndBannedWords() {
    Assertions.assertEquals(
        listOf("ham" to 1),
        wordcloudStats(listOf("spam"), listOf("spam", " "), listOf(" spam ", "", "ham")))
  }

  @Test
  fun shouldDropVariantsOfBannedWords() {
    Assertions.assertEquals(
        listOf("ham" to 1), wordcloudStats(listOf("Spam"), listOf("spam!", "SPAM", "ham")))
  }

  @Test
  fun shouldRejectStatsForRoundOfOtherFormat() {
    givenRound(ChoiceContentFormatData(listOf("A"), null, false), ChoiceAnswerFormatData(listOf(0)))
    Assertions.assertThrows(ContentFormatDataInvalidException::class.java) {
      roundStatsService.getWordcloudRoundStatsByRoundId(ROUND_ID)
    }

    givenRound(WordcloudContentFormatData(), WordcloudAnswerFormatData(listOf("A")))
    Assertions.assertThrows(ContentFormatDataInvalidException::class.java) {
      roundStatsService.getChoiceRoundStatsByRoundId(ROUND_ID)
    }
  }

  @Test
  fun shouldLeaveHiddenWordsOutOfWordcloud() {
    givenRound(WordcloudContentFormatData())
    val visible = Answer(formatData = WordcloudAnswerFormatData(listOf("ham")))
    val hidden = Answer(formatData = WordcloudAnswerFormatData(listOf("spam")), hidden = true)
    Mockito.`when`(answerServiceImpl.findByRoundId(ROUND_ID)).thenReturn(listOf(visible, hidden))
    Mockito.`when`(answerServiceImpl.findByRoundIdAndHiddenFalseOrderByIdAsc(ROUND_ID))
        .thenReturn(listOf(visible))

    val stats = roundStatsService.getWordcloudRoundStatsByRoundId(ROUND_ID)

    Assertions.assertEquals(listOf("ham"), stats.words)
    Assertions.assertEquals(listOf(1), stats.counts)
  }

  @Test
  fun shouldRejectUnknownRound() {
    Mockito.`when`(roundServiceImpl.findById(ROUND_ID)).thenReturn(Optional.empty())
    Assertions.assertThrows(RoundNotFoundException::class.java) {
      roundStatsService.getChoiceRoundStatsByRoundId(ROUND_ID)
    }
    Assertions.assertThrows(RoundNotFoundException::class.java) {
      roundStatsService.getWordcloudRoundStatsByRoundId(ROUND_ID)
    }
  }

  private fun numericStats(
      formatData: NumericContentFormatData,
      vararg numbers: Double?,
      correctOptionsPublished: Boolean? = true
  ): NumericContentRoundStats {
    val answers = numbers.map { it?.let { number -> NumericAnswerFormatData(number) } }
    givenRound(
        formatData, *answers.toTypedArray(), correctOptionsPublished = correctOptionsPublished)
    return roundStatsService.getNumericRoundStatsByRoundId(ROUND_ID, reader)
  }

  private fun givenReaderMayEditContent(mayEdit: Boolean) {
    Mockito.`when`(permissionEvaluator.hasPermission(reader, CONTENT_ID, "Content", "write"))
        .thenReturn(mayEdit)
  }

  private fun correctAnswerFraction(correctOptionsPublished: Boolean) =
      numericStats(
              NumericContentFormatData(0.0, 10.0, 2.0),
              2.0,
              5.0,
              correctOptionsPublished = correctOptionsPublished)
          .correctAnswerFraction

  @Test
  fun shouldWithholdCorrectAnswerFractionFromParticipantBeforeTheSolutionIsPublished() {
    givenReaderMayEditContent(false)
    Assertions.assertNull(correctAnswerFraction(correctOptionsPublished = false))
  }

  @Test
  fun shouldShowCorrectAnswerFractionToEditorBeforeTheSolutionIsPublished() {
    givenReaderMayEditContent(true)
    Assertions.assertEquals(0.5, correctAnswerFraction(correctOptionsPublished = false))
  }

  @Test
  fun shouldShowCorrectAnswerFractionToEveryoneOnceTheSolutionIsPublished() {
    givenReaderMayEditContent(false)
    Assertions.assertEquals(0.5, correctAnswerFraction(correctOptionsPublished = true))
    givenReaderMayEditContent(true)
    Assertions.assertEquals(0.5, correctAnswerFraction(correctOptionsPublished = true))
  }

  /** Subscriptions share these stats among all subscribers and leave the solution out per one. */
  @Test
  fun shouldIncludeCorrectAnswerFractionInStatsWithSolutionWhoeverReads() {
    givenReaderMayEditContent(false)
    givenRound(
        NumericContentFormatData(0.0, 10.0, 2.0),
        NumericAnswerFormatData(2.0),
        NumericAnswerFormatData(5.0),
        correctOptionsPublished = false)
    val stats = roundStatsService.getNumericRoundStatsWithSolutionByRoundId(ROUND_ID)
    Assertions.assertEquals(0.5, stats.correctAnswerFraction)
    Assertions.assertNull(stats.withoutSolution().correctAnswerFraction)
  }

  @Test
  fun shouldDescribeNumericAnswersWithPopulationVariance() {
    val stats = numericStats(NumericContentFormatData(0.0, 10.0, 2.0), 5.0, 2.0, 1.0, 2.0)
    Assertions.assertEquals(listOf(1.0, 2.0, 5.0), stats.selectedNumbers)
    Assertions.assertEquals(listOf(1, 2, 1), stats.counts)
    Assertions.assertEquals(2.5, stats.mean)
    Assertions.assertEquals(2.0, stats.median)
    Assertions.assertEquals(2.25, stats.variance)
    Assertions.assertEquals(1.5, stats.standardDeviation)
    Assertions.assertEquals(1.0, stats.minimum)
    Assertions.assertEquals(5.0, stats.maximum)
    Assertions.assertEquals(0.5, stats.correctAnswerFraction)
  }

  @Test
  fun shouldAverageTheMiddleNumbersForEvenCountMedian() {
    Assertions.assertEquals(
        2.5, numericStats(NumericContentFormatData(0.0, 10.0), 4.0, 1.0, 3.0, 2.0).median)
    Assertions.assertEquals(
        3.0, numericStats(NumericContentFormatData(0.0, 10.0), 4.0, 1.0, 3.0).median)
  }

  @Test
  fun shouldDescribeSingleAnswerWithoutSpread() {
    val stats = numericStats(NumericContentFormatData(0.0, 10.0, 6.0, 1.0), 7.0)
    Assertions.assertEquals(7.0, stats.mean)
    Assertions.assertEquals(7.0, stats.median)
    Assertions.assertEquals(0.0, stats.variance)
    Assertions.assertEquals(0.0, stats.standardDeviation)
    Assertions.assertEquals(1.0, stats.correctAnswerFraction)
  }

  @Test
  fun shouldZeroNumericStatsWithoutAnswersAndIgnoreAbstentions() {
    val stats = numericStats(NumericContentFormatData(0.0, 10.0, 5.0), null)
    Assertions.assertEquals(listOf<Double>(), stats.selectedNumbers)
    Assertions.assertEquals(
        listOf(0.0, 0.0, 0.0, 0.0, 0.0, 0.0),
        listOf(
            stats.mean,
            stats.median,
            stats.variance,
            stats.standardDeviation,
            stats.minimum,
            stats.maximum))
    Assertions.assertEquals(0.0, stats.correctAnswerFraction)
  }

  @Test
  fun shouldOmitCorrectAnswerFractionWithoutCorrectNumber() {
    Assertions.assertNull(
        numericStats(NumericContentFormatData(0.0, 10.0), 1.0).correctAnswerFraction)
  }

  @Test
  fun shouldLeaveHiddenAnswersOutOfNumericStats() {
    givenRound(NumericContentFormatData(0.0, 10.0))
    val visible = Answer(formatData = NumericAnswerFormatData(2.0))
    val hidden = Answer(formatData = NumericAnswerFormatData(8.0), hidden = true)
    Mockito.`when`(answerServiceImpl.findByRoundId(ROUND_ID)).thenReturn(listOf(visible, hidden))
    Mockito.`when`(answerServiceImpl.findByRoundIdAndHiddenFalseOrderByIdAsc(ROUND_ID))
        .thenReturn(listOf(visible))

    val stats = roundStatsService.getNumericRoundStatsByRoundId(ROUND_ID, reader)

    Assertions.assertEquals(listOf(2.0), stats.selectedNumbers)
    Assertions.assertEquals(listOf(1), stats.counts)
    Assertions.assertEquals(2.0, stats.mean)
  }

  @Test
  fun shouldRejectNumericStatsOfOtherFormat() {
    givenRound(WordcloudContentFormatData())
    Assertions.assertThrows(ContentFormatDataInvalidException::class.java) {
      roundStatsService.getNumericRoundStatsByRoundId(ROUND_ID, reader)
    }
  }

  private fun scaleCounts(neutralOption: Boolean, vararg ratings: Int?): List<Int> {
    val formatData =
        ScaleContentFormatData(ScaleContentFormatData.Template.AGREEMENT, neutralOption)
    givenRound(
        formatData, *ratings.map { it?.let { r -> ScaleAnswerFormatData(r) } }.toTypedArray())
    return roundStatsService.getScaleRoundStatsByRoundId(ROUND_ID).counts
  }

  @Test
  fun shouldCountRatingsPerDisplayedOptionZeroFilled() {
    Assertions.assertEquals(listOf(0, 2, 0, 0, 1), scaleCounts(true, 1, 4, 1))
    Assertions.assertEquals(listOf(0, 0, 0, 0), scaleCounts(false))
  }

  @Test
  fun shouldIgnoreAbstentionsAndRatingsOutsideTheDisplayedOptions() {
    Assertions.assertEquals(listOf(1, 0, 0, 1), scaleCounts(false, null, 0, 4, 3, -1))
  }

  @Test
  fun shouldLeaveHiddenAnswersOutOfScaleCounts() {
    givenRound(ScaleContentFormatData(ScaleContentFormatData.Template.AGREEMENT, false))
    val visible = Answer(formatData = ScaleAnswerFormatData(0))
    val hidden = Answer(formatData = ScaleAnswerFormatData(3), hidden = true)
    Mockito.`when`(answerServiceImpl.findByRoundId(ROUND_ID)).thenReturn(listOf(visible, hidden))
    Mockito.`when`(answerServiceImpl.findByRoundIdAndHiddenFalseOrderByIdAsc(ROUND_ID))
        .thenReturn(listOf(visible))

    Assertions.assertEquals(
        listOf(1, 0, 0, 0), roundStatsService.getScaleRoundStatsByRoundId(ROUND_ID).counts)
  }

  @Test
  fun shouldRejectScaleStatsOfOtherFormat() {
    givenRound(WordcloudContentFormatData())
    Assertions.assertThrows(ContentFormatDataInvalidException::class.java) {
      roundStatsService.getScaleRoundStatsByRoundId(ROUND_ID)
    }
  }

  private fun shortAnswerStats(
      correctTerms: List<String>,
      vararg bodies: String?,
      correctOptionsPublished: Boolean? = true
  ): List<Pair<String, Int>> {
    val answers = bodies.map { it?.let { body -> ShortAnswerAnswerFormatData(body) } }
    givenRound(
        ShortAnswerContentFormatData(correctTerms),
        *answers.toTypedArray(),
        correctOptionsPublished = correctOptionsPublished)
    val stats = roundStatsService.getShortAnswerRoundStatsByRoundId(ROUND_ID, reader)
    return stats.texts.zip(stats.counts)
  }

  @Test
  fun shouldNotLabelGroupWithCorrectTermForParticipantBeforeTheSolutionIsPublished() {
    givenReaderMayEditContent(false)
    Assertions.assertEquals(
        listOf("frankfurt am main" to 2),
        shortAnswerStats(
            listOf("Frankfurt am Main"),
            "frankfurt am main",
            "frankfurt am main",
            correctOptionsPublished = false))
  }

  @Test
  fun shouldLabelGroupWithCorrectTermForEditorBeforeTheSolutionIsPublished() {
    givenReaderMayEditContent(true)
    Assertions.assertEquals(
        listOf("Frankfurt am Main" to 2),
        shortAnswerStats(
            listOf("Frankfurt am Main"),
            "frankfurt am main",
            "frankfurt am main",
            correctOptionsPublished = false))
  }

  @Test
  fun shouldLabelGroupWithCorrectTermForEveryoneOnceTheSolutionIsPublished() {
    givenReaderMayEditContent(false)
    Assertions.assertEquals(
        listOf("Frankfurt am Main" to 2),
        shortAnswerStats(listOf("Frankfurt am Main"), "frankfurt am main", "frankfurt am main"))
    givenReaderMayEditContent(true)
    Assertions.assertEquals(
        listOf("Frankfurt am Main" to 2),
        shortAnswerStats(listOf("Frankfurt am Main"), "frankfurt am main", "frankfurt am main"))
  }

  /** Subscriptions share these stats among all subscribers and relabel them per one. */
  @Test
  fun shouldLabelGroupWithCorrectTermInStatsWithSolutionWhoeverReads() {
    givenReaderMayEditContent(false)
    givenRound(
        ShortAnswerContentFormatData(listOf("Frankfurt am Main")),
        ShortAnswerAnswerFormatData("frankfurt am main"),
        ShortAnswerAnswerFormatData("Hanau"),
        correctOptionsPublished = false)
    val stats = roundStatsService.getShortAnswerRoundStatsWithSolutionByRoundId(ROUND_ID)
    Assertions.assertEquals(listOf("Frankfurt am Main", "Hanau"), stats.texts)
    Assertions.assertEquals(listOf("frankfurt am main", "Hanau"), stats.withoutSolution().texts)
    Assertions.assertEquals(stats.counts, stats.withoutSolution().counts)
  }

  @Test
  fun shouldLabelGroupOfCorrectTermWithItsOwnSpelling() {
    Assertions.assertEquals(
        listOf("Frankfurt am Main" to 3, "Hanau" to 1),
        shortAnswerStats(
            listOf("Frankfurt am Main"),
            "frankfurt am main",
            "Hanau",
            "FRANKFURT AM MAIN!",
            "frankfurt am main"))
  }

  @Test
  fun shouldLabelOtherGroupsWithTheirMostCommonVariant() {
    Assertions.assertEquals(
        listOf("hanau" to 3, "Offenbach" to 1),
        shortAnswerStats(listOf("Offenbach"), "Hanau", "hanau", " hanau ", "offenbach"))
  }

  @Test
  fun shouldIgnoreBlankAnswersAndAbstentions() {
    Assertions.assertEquals(
        listOf("Offenbach" to 1), shortAnswerStats(listOf("Offenbach"), " ", null, "Offenbach"))
  }

  @Test
  fun shouldLeaveShortAnswersMatchingABannedKeywordOutIncludingACorrectTerm() {
    val formatData = ShortAnswerContentFormatData(listOf("Frankfurt am Main"))
    formatData.addBannedKeyword("SPAM")
    formatData.addBannedKeyword("frankfurt am main")
    givenRound(
        formatData,
        ShortAnswerAnswerFormatData("Spam!"),
        ShortAnswerAnswerFormatData("Frankfurt am Main"),
        ShortAnswerAnswerFormatData("Hanau"),
        ShortAnswerAnswerFormatData("Spam and eggs"))
    val stats = roundStatsService.getShortAnswerRoundStatsByRoundId(ROUND_ID, reader)
    // A keyword matches the whole answer, so an answer merely containing it stays.
    Assertions.assertEquals(listOf("Hanau", "Spam and eggs"), stats.texts)
    Assertions.assertEquals(listOf(1, 1), stats.counts)
  }

  @Test
  fun shouldLeaveHiddenShortAnswersOut() {
    givenRound(ShortAnswerContentFormatData(listOf("Offenbach")))
    val visible = Answer(formatData = ShortAnswerAnswerFormatData("Offenbach"))
    val hidden = Answer(formatData = ShortAnswerAnswerFormatData("Hanau"), hidden = true)
    Mockito.`when`(answerServiceImpl.findByRoundId(ROUND_ID)).thenReturn(listOf(visible, hidden))
    Mockito.`when`(answerServiceImpl.findByRoundIdAndHiddenFalseOrderByIdAsc(ROUND_ID))
        .thenReturn(listOf(visible))

    val stats = roundStatsService.getShortAnswerRoundStatsByRoundId(ROUND_ID, reader)

    Assertions.assertEquals(listOf("Offenbach"), stats.texts)
  }

  @Test
  fun shouldRejectShortAnswerStatsOfOtherFormat() {
    givenRound(WordcloudContentFormatData())
    Assertions.assertThrows(ContentFormatDataInvalidException::class.java) {
      roundStatsService.getShortAnswerRoundStatsByRoundId(ROUND_ID, reader)
    }
  }

  @Test
  fun shouldCountSortCombinationsMostFrequentFirstAndTiesInAnswerOrder() {
    val orders = listOf(listOf(1, 0, 2), listOf(0, 1, 2), listOf(2, 1, 0), listOf(0, 1, 2), null)
    givenRound(
        SortContentFormatData(listOf("A", "B", "C")),
        *orders.map { it?.let { order -> SortAnswerFormatData(order) } }.toTypedArray())

    val combinations = roundStatsService.getSortRoundStatsByRoundId(ROUND_ID).combinations

    Assertions.assertEquals(
        listOf(
            SortCombination(listOf(0, 1, 2), 2),
            SortCombination(listOf(1, 0, 2), 1),
            SortCombination(listOf(2, 1, 0), 1)),
        combinations)
  }

  @Test
  fun shouldReturnNoSortCombinationsWithoutAnswers() {
    givenRound(SortContentFormatData(listOf("A", "B")))
    Assertions.assertEquals(
        listOf<SortCombination>(),
        roundStatsService.getSortRoundStatsByRoundId(ROUND_ID).combinations)
  }

  @Test
  fun shouldRejectSortStatsOfOtherFormat() {
    givenRound(WordcloudContentFormatData())
    Assertions.assertThrows(ContentFormatDataInvalidException::class.java) {
      roundStatsService.getSortRoundStatsByRoundId(ROUND_ID)
    }
  }

  private fun prioritizationSums(vararg assignedPoints: List<Int>?): List<Int> {
    val answers =
        assignedPoints.map { it?.let { points -> PrioritizationAnswerFormatData(points) } }
    givenRound(PrioritizationContentFormatData(listOf("A", "B", "C")), *answers.toTypedArray())
    return roundStatsService.getPrioritizationRoundStatsByRoundId(ROUND_ID).assignedPoints
  }

  @Test
  fun shouldSumAssignedPointsPerOption() {
    Assertions.assertEquals(
        listOf(150, 30, 20), prioritizationSums(listOf(100, 0, 0), listOf(50, 30, 20)))
  }

  @Test
  fun shouldIgnoreAbstentionsAndCountMissingPointsAsZero() {
    Assertions.assertEquals(listOf(60, 40, 0), prioritizationSums(null, listOf(60, 40), listOf()))
  }

  @Test
  fun shouldReportZeroPointsPerOptionWithoutAnswers() {
    Assertions.assertEquals(listOf(0, 0, 0), prioritizationSums())
  }

  @Test
  fun shouldLeaveHiddenAnswersOutOfPrioritizationSums() {
    givenRound(PrioritizationContentFormatData(listOf("A", "B", "C")))
    val visible = Answer(formatData = PrioritizationAnswerFormatData(listOf(60, 40, 0)))
    val hidden =
        Answer(formatData = PrioritizationAnswerFormatData(listOf(0, 0, 100)), hidden = true)
    Mockito.`when`(answerServiceImpl.findByRoundId(ROUND_ID)).thenReturn(listOf(visible, hidden))
    Mockito.`when`(answerServiceImpl.findByRoundIdAndHiddenFalseOrderByIdAsc(ROUND_ID))
        .thenReturn(listOf(visible))

    Assertions.assertEquals(
        listOf(60, 40, 0),
        roundStatsService.getPrioritizationRoundStatsByRoundId(ROUND_ID).assignedPoints)
  }

  @Test
  fun shouldRejectPrioritizationStatsOfOtherFormat() {
    givenRound(WordcloudContentFormatData())
    Assertions.assertThrows(ContentFormatDataInvalidException::class.java) {
      roundStatsService.getPrioritizationRoundStatsByRoundId(ROUND_ID)
    }
  }

  private fun binaryCounts(vararg answers: Boolean?): List<Int> {
    val formatData = answers.map { it?.let { answer -> BinaryAnswerFormatData(answer) } }
    givenRound(BinaryContentFormatData(true), *formatData.toTypedArray())
    return roundStatsService.getBinaryRoundStatsByRoundId(ROUND_ID).selectionCounts
  }

  @Test
  fun shouldCountYesBeforeNo() {
    Assertions.assertEquals(listOf(2, 1), binaryCounts(true, false, true))
  }

  @Test
  fun shouldIgnoreAbstentionsInBinaryCounts() {
    Assertions.assertEquals(listOf(0, 1), binaryCounts(null, false))
    Assertions.assertEquals(listOf(0, 0), binaryCounts())
  }

  @Test
  fun shouldLeaveHiddenAnswersOutOfBinaryCounts() {
    givenRound(BinaryContentFormatData(true))
    val visible = Answer(formatData = BinaryAnswerFormatData(true))
    val hidden = Answer(formatData = BinaryAnswerFormatData(false), hidden = true)
    Mockito.`when`(answerServiceImpl.findByRoundId(ROUND_ID)).thenReturn(listOf(visible, hidden))
    Mockito.`when`(answerServiceImpl.findByRoundIdAndHiddenFalseOrderByIdAsc(ROUND_ID))
        .thenReturn(listOf(visible))

    Assertions.assertEquals(
        listOf(1, 0), roundStatsService.getBinaryRoundStatsByRoundId(ROUND_ID).selectionCounts)
  }

  @Test
  fun shouldRejectBinaryStatsOfOtherFormat() {
    givenRound(WordcloudContentFormatData())
    Assertions.assertThrows(ContentFormatDataInvalidException::class.java) {
      roundStatsService.getBinaryRoundStatsByRoundId(ROUND_ID)
    }
  }
}
