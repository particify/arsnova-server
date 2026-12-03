/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.qna.internal.api

import net.particify.arsnova.core4.common.event.EventSink
import net.particify.arsnova.core4.qna.Qna
import org.springframework.stereotype.Component
import reactor.core.publisher.Flux

@Component
class QnaEventPublisher {
  private val updateQnaStateSink = EventSink.create<Qna>("Q&A state changed") { it.id }
  private val updateActivePostSink = EventSink.create<Qna>("active post updated") { it.id }

  fun publishQnaStateChanged(qna: Qna) {
    updateQnaStateSink.publishAfterCommit(qna)
  }

  fun qnaStateChangedFlux(): Flux<Qna> {
    return updateQnaStateSink.asFlux()
  }

  fun publishUpdatedActivePost(qna: Qna) {
    updateActivePostSink.publishAfterCommit(qna)
  }

  fun activePostUpdatedFlux(): Flux<Qna> {
    return updateActivePostSink.asFlux()
  }
}
