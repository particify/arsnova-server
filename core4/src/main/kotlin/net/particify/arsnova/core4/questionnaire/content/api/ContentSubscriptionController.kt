/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.content.api

import graphql.execution.DataFetcherResult
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import net.particify.arsnova.core4.questionnaire.content.Content
import net.particify.arsnova.core4.questionnaire.content.ContentPermissionEvaluator
import net.particify.arsnova.core4.questionnaire.questionnaire.api.isSubscriberModerating
import net.particify.arsnova.core4.questionnaire.round.api.AnswerChangedEvent
import net.particify.arsnova.core4.questionnaire.round.api.QuestionnaireSubscriptionProperties
import net.particify.arsnova.core4.questionnaire.round.api.RoundStatsEventPublisher
import net.particify.arsnova.core4.questionnaire.round.api.SharedFluxRegistry
import org.slf4j.LoggerFactory
import org.springframework.graphql.data.method.annotation.Argument
import org.springframework.graphql.data.method.annotation.SchemaMapping
import org.springframework.graphql.data.method.annotation.SubscriptionMapping
import org.springframework.security.access.PermissionEvaluator
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.Authentication
import org.springframework.stereotype.Controller
import reactor.core.publisher.Flux

@Controller
@PreAuthorize("hasRole('USER')")
@SchemaMapping(typeName = "Subscription")
class ContentSubscriptionController(
    private val roundStatsEventPublisher: RoundStatsEventPublisher,
    private val contentSnapshotReader: ContentSnapshotReader,
    private val contentPermissionEvaluator: ContentPermissionEvaluator,
    private val permissionEvaluator: PermissionEvaluator,
    subscriptionProperties: QuestionnaireSubscriptionProperties
) {
  private val logger = LoggerFactory.getLogger(javaClass)

  private data class ContentKey(val questionnaireId: UUID, val contentId: UUID)

  private val sharedContents =
      SharedFluxRegistry<ContentKey, ContentSnapshot>(
          subscriptionProperties.sampleInterval, replayToJoiners = false) { key ->
            roundStatsEventPublisher.answerChangedFlux().filter { it.contentId == key.contentId }
          }

  /**
   * Emits a content of the questionnaire whenever one of its answers changed, at most once per
   * sample interval per content. The first answer to a content joins the subscriber to the
   * content's computation, which all subscribers of the content share, see [SharedFluxRegistry]. A
   * subscriber joining it is not handed the content computed last: that predates the answer which
   * joined it, and might show a release withdrawn since, so it waits for the recomputation.
   *
   * The computation reads the content's statistics along with it, and the emission hands them to
   * the field resolvers cut to the subscriber, so that resolving the statistics reads nothing per
   * subscriber. That holds for the fields the webclient selects; others, such as the format data,
   * are still resolved per subscriber.
   *
   * Any content of the questionnaire can be answered, but participants may only see the released
   * ones, and release can change while subscribed, so every emission is checked against the content
   * it carries, which takes no database read. Whether the subscriber moderates the questionnaire,
   * and so sees every content and its statistics, is decided once here, see
   * [isSubscriberModerating]. A content moved to another questionnaire is no longer emitted, since
   * that decision does not apply to it.
   *
   * A content whose computation failed to start is skipped rather than ending the subscription for
   * every other content, and the next answer to it joins it again.
   */
  @SubscriptionMapping
  @PreAuthorize("hasPermission(#questionnaireId, 'Questionnaire', 'read')")
  fun questionnaireContentUpdated(
      @Argument questionnaireId: UUID,
      authentication: Authentication
  ): Flux<DataFetcherResult<Content>> {
    val moderator = permissionEvaluator.isSubscriberModerating(authentication, questionnaireId)
    return Flux.defer {
          val joined = ConcurrentHashMap.newKeySet<UUID>()
          roundStatsEventPublisher
              .answerChangedFlux()
              .filter { event: AnswerChangedEvent -> event.questionnaireId == questionnaireId }
              .map { it.contentId }
              .filter { joined.add(it) }
              .flatMap { contentId ->
                sharedContents
                    .flux(ContentKey(questionnaireId, contentId)) {
                      contentSnapshotReader.read(contentId)
                    }
                    .onErrorResume {
                      logger.warn("Skipped content {} after a failed computation.", contentId, it)
                      joined.remove(contentId)
                      Flux.empty()
                    }
              }
        }
        .filter { it.content.questionnaire?.id == questionnaireId }
        .filter { moderator || contentPermissionEvaluator.isVisibleToParticipants(it.content) }
        .map { cutToSubscriber(it, moderator) }
  }

  private fun cutToSubscriber(
      snapshot: ContentSnapshot,
      moderator: Boolean
  ): DataFetcherResult<Content> =
      snapshot.forReader(
          statisticsVisible =
              moderator ||
                  contentPermissionEvaluator.areStatisticsPublishedToParticipants(snapshot.content),
          solutionVisible =
              moderator ||
                  contentPermissionEvaluator.isSolutionPublishedToParticipants(snapshot.content))
}
