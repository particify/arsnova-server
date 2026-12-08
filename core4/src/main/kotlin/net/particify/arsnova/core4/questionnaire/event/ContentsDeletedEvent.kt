/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.event

import java.util.UUID
import net.particify.arsnova.core4.common.event.EntitiesDeletedEvent
import org.jmolecules.event.annotation.DomainEvent

/**
 * [roomId] is the room of the questionnaire [id], null for a room-less one such as a template's.
 */
@DomainEvent
data class ContentsDeletedEvent(override val id: UUID, override val count: Int, val roomId: UUID?) :
    ContentEvent, EntitiesDeletedEvent<UUID>
