/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.event

import java.util.UUID
import net.particify.arsnova.core4.common.event.EntityDeletedEvent
import org.jmolecules.event.annotation.DomainEvent

/**
 * [roomId] is the room of the content's questionnaire, null for a room-less one such as a
 * template's.
 */
@DomainEvent
data class ContentDeletedEvent(override val id: UUID, val roomId: UUID?) :
    ContentEvent, EntityDeletedEvent<UUID>
