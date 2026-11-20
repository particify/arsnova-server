/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.questionnaire.api

import java.util.UUID
import net.particify.arsnova.core4.common.event.EventSink
import net.particify.arsnova.core4.questionnaire.questionnaire.Questionnaire
import org.springframework.stereotype.Component
import reactor.core.publisher.Flux

data class QuestionnairesChangedEvent(val roomId: UUID, val questionnaireId: UUID)

@Component
class QuestionnaireEventPublisher {

  private val questionnaireUpdatedSink = EventSink.create<UUID>("questionnaire updated")

  private val questionnairesChangedSink =
      EventSink.create<QuestionnairesChangedEvent>("questionnaires changed")

  fun publishQuestionnaireUpdated(questionnaireId: UUID) {
    questionnaireUpdatedSink.publishAfterCommit(questionnaireId)
  }

  /**
   * Signals that the room's list of questionnaires, or a questionnaire's entry in it, changed. The
   * ids are read immediately, so this also works for a questionnaire about to be deleted.
   */
  fun publishQuestionnairesChanged(questionnaire: Questionnaire) {
    val roomId = questionnaire.roomId ?: return
    val questionnaireId = questionnaire.id ?: return
    questionnairesChangedSink.publishAfterCommit(
        QuestionnairesChangedEvent(roomId, questionnaireId))
  }

  fun questionnaireUpdatedFlux(): Flux<UUID> = questionnaireUpdatedSink.asFlux()

  fun questionnairesChangedFlux(): Flux<QuestionnairesChangedEvent> =
      questionnairesChangedSink.asFlux()
}
