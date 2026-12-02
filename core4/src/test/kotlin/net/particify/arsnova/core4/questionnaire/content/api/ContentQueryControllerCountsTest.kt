/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.content.api

import java.util.UUID
import net.particify.arsnova.core4.common.TextRenderingService
import net.particify.arsnova.core4.questionnaire.answer.AnswerRepository
import net.particify.arsnova.core4.questionnaire.answer.AnswerResultState
import net.particify.arsnova.core4.questionnaire.content.Content
import net.particify.arsnova.core4.questionnaire.content.ContentServiceImpl
import net.particify.arsnova.core4.questionnaire.content.SolutionVisibility
import net.particify.arsnova.core4.questionnaire.round.Round
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito

private val ROUND_ID = UUID.randomUUID()

/** Hidden answers are left out of every count, as they are out of the round statistics. */
class ContentQueryControllerCountsTest {
  private val answerRepository = Mockito.mock(AnswerRepository::class.java)
  private val solutionVisibility = Mockito.mock(SolutionVisibility::class.java)
  private val controller =
      ContentQueryController(
          Mockito.mock(ContentServiceImpl::class.java),
          Mockito.mock(TextRenderingService::class.java),
          answerRepository,
          solutionVisibility)
  private val content = Content(id = UUID.randomUUID(), activeRound = Round(id = ROUND_ID))

  /** Only the hidden-filtered queries are stubbed, so a count read any other way comes out as 0. */
  @BeforeEach
  fun givenVisibleCounts() {
    Mockito.`when`(solutionVisibility.maySeeStatistics(content)).thenReturn(true)
    Mockito.`when`(solutionVisibility.maySeeSolution(content)).thenReturn(true)
    Mockito.`when`(answerRepository.countByRoundIdAndHiddenFalse(ROUND_ID)).thenReturn(3)
    Mockito.`when`(
            answerRepository.countByRoundIdAndHiddenFalseAndResult(
                ROUND_ID, AnswerResultState.CORRECT))
        .thenReturn(2)
    Mockito.`when`(
            answerRepository.countByRoundIdAndHiddenFalseAndResult(
                ROUND_ID, AnswerResultState.ABSTAINED))
        .thenReturn(1)
  }

  @Test
  fun shouldCountOnlyVisibleAnswers() {
    Assertions.assertEquals(
        listOf(3, 1, 2),
        listOf(
            controller.answerCount(content),
            controller.abstentionCount(content),
            controller.correctAnswerCount(content)))
  }

  /** A content computed for every subscriber carries its statistics, cut to the reader already. */
  @Test
  fun shouldTakeTheCountsFromStatisticsWithoutReading() {
    val statistics = ContentStatistics(5, null, null, true)
    Assertions.assertEquals(
        listOf(5, null, null),
        listOf(
            controller.answerCount(content, statistics),
            controller.abstentionCount(content, statistics),
            controller.correctAnswerCount(content, statistics)))
    Mockito.verifyNoInteractions(answerRepository)
  }
}
