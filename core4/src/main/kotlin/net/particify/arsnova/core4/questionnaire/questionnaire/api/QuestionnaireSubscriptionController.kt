/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.questionnaire.api

import java.util.UUID
import net.particify.arsnova.core4.questionnaire.questionnaire.Questionnaire
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnairePermissionEvaluator
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnaireServiceImpl
import net.particify.arsnova.core4.questionnaire.round.api.RefCountedRegistry
import org.slf4j.LoggerFactory
import org.springframework.data.repository.findByIdOrNull
import org.springframework.graphql.data.method.annotation.Argument
import org.springframework.graphql.data.method.annotation.SchemaMapping
import org.springframework.graphql.data.method.annotation.SubscriptionMapping
import org.springframework.security.access.PermissionEvaluator
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.Authentication
import org.springframework.stereotype.Controller
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers

@Controller
@PreAuthorize("hasRole('USER')")
@SchemaMapping(typeName = "Subscription")
class QuestionnaireSubscriptionController(
    private val questionnaireEventPublisher: QuestionnaireEventPublisher,
    private val questionnaireServiceImpl: QuestionnaireServiceImpl,
    private val questionnairePermissionEvaluator: QuestionnairePermissionEvaluator,
    private val permissionEvaluator: PermissionEvaluator
) {
  private val logger = LoggerFactory.getLogger(javaClass)

  internal val sharedUpdates = RefCountedRegistry<UUID, Flux<Questionnaire>>()

  /**
   * Emits the questionnaire whenever it changed. All subscribers of a questionnaire share one read
   * per change, see [createSharedUpdates].
   *
   * The questionnaire can be unpublished while subscribed, so every emission is checked against
   * whether participants may read the questionnaire it carries, which takes no database read. Its
   * released range needs no check of its own: the range's end is released by definition once the
   * questionnaire is readable. Whether the subscriber moderates the questionnaire, and so may read
   * it anyway, is decided once here, see [isSubscriberModerating].
   */
  @SubscriptionMapping
  @PreAuthorize("hasPermission(#questionnaireId, 'Questionnaire', 'read')")
  fun questionnaireUpdated(
      @Argument questionnaireId: UUID,
      authentication: Authentication
  ): Flux<Questionnaire> {
    val moderator = permissionEvaluator.isSubscriberModerating(authentication, questionnaireId)
    return sharedUpdates
        .computeIfAbsent(questionnaireId) { createSharedUpdates(questionnaireId, it) }
        .filter { moderator || questionnairePermissionEvaluator.isReadableByParticipants(it) }
  }

  @SubscriptionMapping
  @PreAuthorize("hasPermission(#roomId, 'Room', 'read')")
  fun questionnairesChanged(@Argument roomId: UUID): Flux<UUID> {
    return questionnaireEventPublisher
        .questionnairesChangedFlux()
        .filter { it.roomId == roomId }
        .map { it.questionnaireId }
  }

  /**
   * Reads the questionnaire once per change, off the event thread, and shares it with all
   * subscribers. A change arriving while the read before is still running replaces any change
   * waiting for it, so the event stream is never held up. A failed read is skipped rather than
   * ending the stream for every subscriber. The stream unregisters itself once its last subscriber
   * has left, see [RefCountedRegistry].
   */
  private fun createSharedUpdates(
      questionnaireId: UUID,
      unregister: () -> Unit
  ): Flux<Questionnaire> =
      questionnaireEventPublisher
          .questionnaireUpdatedFlux()
          .filter { it == questionnaireId }
          .onBackpressureLatest()
          .concatMap({ read(questionnaireId) }, 1)
          .doFinally { unregister() }
          .publish()
          .refCount()

  private fun read(questionnaireId: UUID): Mono<Questionnaire> =
      Mono.fromCallable { questionnaireServiceImpl.findByIdOrNull(questionnaireId) }
          .subscribeOn(Schedulers.boundedElastic())
          .onErrorResume {
            logger.warn("Skipped a failed read of questionnaire {}.", questionnaireId, it)
            Mono.empty()
          }
}
