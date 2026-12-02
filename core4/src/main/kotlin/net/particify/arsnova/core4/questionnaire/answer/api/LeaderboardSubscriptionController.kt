/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.answer.api

import java.util.Locale
import java.util.UUID
import net.particify.arsnova.core4.questionnaire.answer.LeaderboardPage
import net.particify.arsnova.core4.questionnaire.answer.LeaderboardServiceImpl
import net.particify.arsnova.core4.questionnaire.questionnaire.api.isSubscriberModerating
import net.particify.arsnova.core4.user.AuthenticatedUser
import org.springframework.graphql.data.method.annotation.Argument
import org.springframework.graphql.data.method.annotation.SchemaMapping
import org.springframework.graphql.data.method.annotation.SubscriptionMapping
import org.springframework.security.access.PermissionEvaluator
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.Authentication
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Controller
import reactor.core.publisher.Flux
import reactor.core.scheduler.Schedulers

@Controller
@PreAuthorize("hasRole('USER')")
@SchemaMapping(typeName = "Subscription")
class LeaderboardSubscriptionController(
    private val leaderboardFluxRegistry: LeaderboardFluxRegistry,
    private val leaderboardServiceImpl: LeaderboardServiceImpl,
    private val permissionEvaluator: PermissionEvaluator
) {

  /**
   * Emits the leaderboard whenever one of the questionnaire's answers changed, at most once per
   * sample interval. All subscribers of a questionnaire share one computation; only cutting it to
   * size and localizing the aliases happens per subscriber, and neither touches the database. That
   * holds for the fields the webclient selects.
   *
   * The questionnaire can be unpublished, or its leaderboard disabled, while subscribed, so every
   * ranking is checked against whether participants may read it, which the shared computation read
   * along with it. Whether the subscriber moderates the questionnaire, and so may read it anyway,
   * is decided once here, see [isSubscriberModerating]. Cutting the ranking to the subscriber's
   * page takes no database read but scales with the ranking, so it runs on the parallel scheduler,
   * keeping the shared computation from serving one subscriber after another and the bounded
   * elastic threads free for the blocking reads.
   *
   * A content of another questionnaire is rejected before subscribing, rather than failing the
   * shared computation once the first answer arrives.
   */
  @SubscriptionMapping
  @PreAuthorize("hasPermission(#questionnaireId, 'Questionnaire', 'readLeaderboard')")
  fun questionnaireLeaderboardUpdated(
      @Argument questionnaireId: UUID,
      @Argument contentId: UUID?,
      @Argument limit: Int?,
      @AuthenticationPrincipal user: AuthenticatedUser,
      authentication: Authentication,
      locale: Locale
  ): Flux<LeaderboardPage> {
    contentId?.let { leaderboardServiceImpl.requireContentOfQuestionnaire(questionnaireId, it) }
    val userId = user.id
    val maySeeUnpublishedResults =
        leaderboardServiceImpl.maySeeUnpublishedResults(questionnaireId, contentId)
    val moderator = permissionEvaluator.isSubscriberModerating(authentication, questionnaireId)
    return leaderboardFluxRegistry
        .leaderboardFlux(questionnaireId, contentId)
        .filter { moderator || it.readableByParticipants }
        .publishOn(Schedulers.parallel())
        .map {
          leaderboardServiceImpl.toPage(it.entries, userId, limit, locale, maySeeUnpublishedResults)
        }
  }
}
