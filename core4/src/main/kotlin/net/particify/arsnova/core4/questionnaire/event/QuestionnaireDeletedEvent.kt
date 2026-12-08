/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.event

import java.util.UUID
import net.particify.arsnova.core4.common.event.EntityDeletedEvent
import org.jmolecules.event.annotation.DomainEvent

/**
 * [roomId] is the questionnaire's room, null for a room-less questionnaire such as a template's.
 */
@DomainEvent
data class QuestionnaireDeletedEvent(override val id: UUID, val roomId: UUID?) :
    QuestionnaireEvent, EntityDeletedEvent<UUID>
