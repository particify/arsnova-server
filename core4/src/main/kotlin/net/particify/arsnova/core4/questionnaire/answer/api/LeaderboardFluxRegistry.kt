/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.answer.api

import java.util.UUID
import net.particify.arsnova.core4.questionnaire.answer.LeaderboardServiceImpl
import net.particify.arsnova.core4.questionnaire.answer.QuestionnaireRanking
import net.particify.arsnova.core4.questionnaire.questionnaire.api.QuestionnaireEventPublisher
import net.particify.arsnova.core4.questionnaire.round.api.QuestionnaireSubscriptionProperties
import net.particify.arsnova.core4.questionnaire.round.api.RefCountedRegistry
import net.particify.arsnova.core4.questionnaire.round.api.RoundStatsEventPublisher
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import reactor.core.publisher.Flux
import reactor.core.publisher.Mono
import reactor.core.scheduler.Schedulers

/**
 * Holds one leaderboard computation per questionnaire and content, shared by all of its
 * subscribers. A room can hold a four-digit number of participants, and giving each of them their
 * own database-backed recomputation exhausts the connection pool, which takes down every other
 * request of the service along with the leaderboard.
 */
@Component
class LeaderboardFluxRegistry(
    private val roundStatsEventPublisher: RoundStatsEventPublisher,
    private val questionnaireEventPublisher: QuestionnaireEventPublisher,
    private val leaderboardServiceImpl: LeaderboardServiceImpl,
    private val subscriptionProperties: QuestionnaireSubscriptionProperties
) {
  private val logger = LoggerFactory.getLogger(javaClass)

  private data class LeaderboardKey(val questionnaireId: UUID, val contentId: UUID?)

  private val sharedFluxes = RefCountedRegistry<LeaderboardKey, Flux<QuestionnaireRanking>>()

  /**
   * Returns the stream of rankings for the questionnaire. The stream starts with the current
   * ranking, and a subscriber joining an ongoing stream is handed the ranking computed last, so
   * neither has to wait for the next answer to see anything. The entries are unlocalized and
   * complete; paging, localization and the decision whether to hand a ranking on are per
   * subscriber.
   */
  fun leaderboardFlux(questionnaireId: UUID, contentId: UUID?): Flux<QuestionnaireRanking> {
    val key = LeaderboardKey(questionnaireId, contentId)
    return sharedFluxes.computeIfAbsent(key) { unregister ->
      rankings(key).doFinally { unregister() }.replay(1).refCount()
    }
  }

  /**
   * Answers and updates of the questionnaire trigger a sampled recomputation. The latter covers
   * publishing the solution, which reveals correctness and points of answers given before, and a
   * change of whether participants may read the leaderboard. The events are subscribed to before
   * the initial trigger is emitted, so no change falls between the two.
   *
   * A failed computation, e.g. a transient database error or a content deleted meanwhile, is
   * skipped: ending the stream would end it for every subscriber. The pipeline unregisters itself
   * once its last subscriber has left, see [RefCountedRegistry].
   */
  private fun rankings(key: LeaderboardKey): Flux<QuestionnaireRanking> {
    val answerChanges: Flux<UUID> =
        roundStatsEventPublisher.answerChangedFlux().map { it.questionnaireId }
    val sampledChanges: Flux<UUID> =
        Flux.merge(answerChanges, questionnaireEventPublisher.questionnaireUpdatedFlux())
            .filter { it == key.questionnaireId }
            .sample(subscriptionProperties.sampleInterval)
    return Flux.merge(sampledChanges, Mono.just(key.questionnaireId)).concatMap { _ ->
      findLeaderboard(key).onErrorResume { skipFailed(key, it) }
    }
  }

  private fun skipFailed(key: LeaderboardKey, error: Throwable): Mono<QuestionnaireRanking> {
    logger.warn("Skipped a failed leaderboard computation for {}.", key, error)
    return Mono.empty()
  }

  /** The read blocks on the database, so it is kept off the event thread. */
  private fun findLeaderboard(key: LeaderboardKey): Mono<QuestionnaireRanking> =
      Mono.fromCallable { leaderboardServiceImpl.findRanking(key.questionnaireId, key.contentId) }
          .subscribeOn(Schedulers.boundedElastic())
}
