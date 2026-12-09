/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.event

import java.util.UUID
import org.jmolecules.event.annotation.DomainEvent

/**
 * [roomId] is the room of the duplicate's questionnaire, null for a room-less one such as a
 * template's.
 */
@DomainEvent
class ContentDuplicatedEvent(
    val originalContentId: UUID,
    val duplicatedContentId: UUID,
    val roomId: UUID?
) : ContentEvent
