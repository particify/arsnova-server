/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.event

import java.util.UUID
import org.jmolecules.event.annotation.DomainEvent

/** [roomId] is the duplicate's room, null for a room-less duplicate such as a template's. */
@DomainEvent
class QuestionnaireDuplicatedEvent(
    val originalQuestionnaireId: UUID,
    val duplicatedQuestionnaireId: UUID,
    val roomId: UUID?
) : QuestionnaireEvent
