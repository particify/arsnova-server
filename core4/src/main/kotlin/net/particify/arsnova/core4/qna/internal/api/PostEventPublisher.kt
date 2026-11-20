/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.qna.internal.api

import java.util.UUID
import net.particify.arsnova.core4.common.event.EventSink
import net.particify.arsnova.core4.qna.Post
import net.particify.arsnova.core4.qna.Reply
import org.springframework.stereotype.Component
import reactor.core.publisher.Flux

@Suppress("TooManyFunctions")
@Component
class PostEventPublisher {
  private val createPostSink = EventSink.create<Post>("post created") { it.id }
  private val deletePostSink = EventSink.create<Post>("post deleted") { it.id }
  private val acceptPostSink = EventSink.create<Post>("post accepted") { it.id }
  private val rejectPostSink = EventSink.create<Post>("post rejected") { it.id }
  private val createReplySink = EventSink.create<CreateReplyEvent>("reply created") { it.reply.id }
  private val markedPostFavoriteSink = EventSink.create<Post>("post marked favorite") { it.id }
  private val markedPostCorrectSink = EventSink.create<Post>("post marked correct") { it.id }
  private val votePostSink = EventSink.create<Post>("post voted") { it.id }

  fun publishPostCreated(post: Post) {
    createPostSink.publish(post)
  }

  fun postCreatedFlux(): Flux<Post> {
    return createPostSink.asFlux()
  }

  fun publishPostDeleted(post: Post) {
    deletePostSink.publish(post)
  }

  fun postDeletedFlux(): Flux<Post> {
    return deletePostSink.asFlux()
  }

  fun publishPostAccepted(post: Post) {
    acceptPostSink.publish(post)
  }

  fun postAcceptedFlux(): Flux<Post> {
    return acceptPostSink.asFlux()
  }

  fun publishPostRejected(post: Post) {
    rejectPostSink.publish(post)
  }

  fun postRejectedFlux(): Flux<Post> {
    return rejectPostSink.asFlux()
  }

  fun publishReplyCreate(postId: UUID, reply: Reply) {
    createReplySink.publish(CreateReplyEvent(postId, reply))
  }

  fun postReplyCreateFlux(): Flux<CreateReplyEvent> {
    return createReplySink.asFlux()
  }

  fun publishPostMarkedFavorite(post: Post) {
    markedPostFavoriteSink.publish(post)
  }

  fun postMarkedFavoriteFlux(): Flux<Post> {
    return markedPostFavoriteSink.asFlux()
  }

  fun publishPostMarkedCorrect(post: Post) {
    markedPostCorrectSink.publish(post)
  }

  fun postMarkedCorrectFlux(): Flux<Post> {
    return markedPostCorrectSink.asFlux()
  }

  fun publishPostVoted(post: Post) {
    votePostSink.publish(post)
  }

  fun postVotedFlux(): Flux<Post> {
    return votePostSink.asFlux()
  }
}
