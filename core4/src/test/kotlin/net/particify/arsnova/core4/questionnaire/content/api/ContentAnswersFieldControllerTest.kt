/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.content.api

import java.util.UUID
import net.particify.arsnova.core4.questionnaire.answer.AnswerRepository
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.graphql.execution.DefaultBatchLoaderRegistry

class ContentAnswersFieldControllerTest {
  private val answerRepository = Mockito.mock(AnswerRepository::class.java)
  private val controller =
      ContentAnswersFieldController(answerRepository, DefaultBatchLoaderRegistry())

  @Test
  fun shouldResolveAListOfContentsWithOneQuery() {
    val answered = UUID.randomUUID()
    val unanswered = UUID.randomUUID()
    val alsoAnswered = UUID.randomUUID()
    val ids = listOf(answered, unanswered, alsoAnswered)
    Mockito.`when`(answerRepository.findContentIdsWithAnswers(ids))
        .thenReturn(setOf(answered, alsoAnswered))

    val result = controller.findHasAnswers(ids)

    Assertions.assertEquals(listOf(true, false, true), ids.map { result[it] })
    Mockito.verify(answerRepository, Mockito.times(1)).findContentIdsWithAnswers(ids)
    Mockito.verifyNoMoreInteractions(answerRepository)
  }
}
