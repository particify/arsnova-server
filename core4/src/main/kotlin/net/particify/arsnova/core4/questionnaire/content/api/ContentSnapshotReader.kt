/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.content.api

import jakarta.transaction.Transactional
import java.util.UUID
import net.particify.arsnova.core4.questionnaire.answer.AnswerRepository
import net.particify.arsnova.core4.questionnaire.answer.AnswerResultState
import net.particify.arsnova.core4.questionnaire.content.ContentRepository
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Component

@Component
class ContentSnapshotReader(
    private val contentRepository: ContentRepository,
    private val answerRepository: AnswerRepository
) {
  /** Reads the content along with its statistics on a single connection; null once it is gone. */
  @Transactional
  fun read(contentId: UUID): ContentSnapshot? {
    val content = contentRepository.findByIdOrNull(contentId) ?: return null
    val counts = content.activeRound?.id?.let(::countByResult) ?: emptyMap()
    return ContentSnapshot(
        content = content,
        answerCount = counts.values.sum(),
        abstentionCount = counts[AnswerResultState.ABSTAINED] ?: 0,
        correctAnswerCount = counts[AnswerResultState.CORRECT] ?: 0,
        hasAnswers = contentId in answerRepository.findContentIdsWithAnswers(listOf(contentId)))
  }

  private fun countByResult(roundId: UUID): Map<AnswerResultState?, Int> =
      answerRepository.countByRoundIdAndHiddenFalseGroupByResult(roundId).associate {
        it.get(0, AnswerResultState::class.java) to it.get(1, Long::class.javaObjectType).toInt()
      }
}
