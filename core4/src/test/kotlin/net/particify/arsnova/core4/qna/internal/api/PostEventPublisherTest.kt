/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.qna.internal.api

import java.util.UUID
import net.particify.arsnova.core4.common.TextRenderingService
import net.particify.arsnova.core4.common.TextRenderingService.TextRenderingOptions
import net.particify.arsnova.core4.qna.Post
import net.particify.arsnova.core4.qna.Qna
import net.particify.arsnova.core4.qna.Reply
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import reactor.core.Disposable

private const val BODY = "A *reply*"
private const val SUBSCRIBER_COUNT = 3

class PostEventPublisherTest {
  private val textRenderingService = Mockito.mock(TextRenderingService::class.java)
  private val publisher = PostEventPublisher(textRenderingService)
  private val post = Post(id = UUID.randomUUID(), qna = Qna(id = UUID.randomUUID()))
  private val reply = Reply(id = UUID.randomUUID(), post = post, body = BODY)
  private val subscriptions = mutableListOf<Disposable>()

  @AfterEach
  fun unsubscribe() {
    subscriptions.forEach { it.dispose() }
  }

  /** The renderings the subscribers saw requested by the time each received the event. */
  private fun renderingsSeenBySubscribers(): List<Int> {
    val seen = mutableListOf<Int>()
    repeat(SUBSCRIBER_COUNT) {
      subscriptions.add(
          publisher.postReplyCreateFlux().subscribe {
            seen.add(Mockito.mockingDetails(textRenderingService).invocations.size)
          })
    }
    publisher.publishReplyCreate(post, reply)
    return seen
  }

  @Test
  fun shouldRenderTheBodyOnceBeforeDeliveringTheReply() {
    Mockito.`when`(textRenderingService.renderText(BODY, TextRenderingOptions()))
        .thenReturn("<p>A <em>reply</em></p>")

    Assertions.assertEquals(List(SUBSCRIBER_COUNT) { 1 }, renderingsSeenBySubscribers())
    Mockito.verify(textRenderingService, Mockito.times(1)).renderText(BODY, TextRenderingOptions())
  }

  @Test
  fun shouldDeliverTheReplyEvenIfRenderingFails() {
    Mockito.`when`(textRenderingService.renderText(BODY, TextRenderingOptions()))
        .thenThrow(IllegalStateException("Formatting service unavailable"))

    Assertions.assertEquals(List(SUBSCRIBER_COUNT) { 1 }, renderingsSeenBySubscribers())
  }
}
