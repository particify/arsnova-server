/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.round.api

import java.util.UUID
import net.particify.arsnova.core4.common.event.EventSink
import org.springframework.stereotype.Component
import reactor.core.publisher.Flux

/**
 * Signals that the answer set of a round changed in a way subscribers need to see. Raised both when
 * an answer is submitted and when one is hidden or unhidden, since hidden answers are excluded from
 * derived data like a content's answer count and its round stats.
 */
data class AnswerChangedEvent(
    val roundId: UUID,
    val contentId: UUID,
    val questionnaireId: UUID,
)

@Component
class RoundStatsEventPublisher {

  private val answerChangedSink = EventSink.create<AnswerChangedEvent>("answer changed")

  /** A deletion nobody follows concerns nobody. */
  private val roundDeletedSink = EventSink.bestEffort<UUID>("round deleted")

  /**
   * Subscribers only ever re-read derived data, so a dropped event costs an update rather than
   * consistency.
   */
  fun publishAnswerChanged(event: AnswerChangedEvent) {
    answerChangedSink.publishAfterCommit(event)
  }

  /** Signals that a round was deleted, so that whoever follows it can let go of it. */
  fun publishRoundDeleted(roundId: UUID) {
    roundDeletedSink.publishAfterCommit(roundId)
  }

  fun answerChangedFlux(): Flux<AnswerChangedEvent> = answerChangedSink.asFlux()

  fun roundDeletedFlux(): Flux<UUID> = roundDeletedSink.asFlux()
}
