/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.answer.api

import java.time.Duration
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import net.particify.arsnova.core4.questionnaire.answer.LeaderboardPage
import net.particify.arsnova.core4.questionnaire.answer.LeaderboardServiceImpl
import net.particify.arsnova.core4.questionnaire.answer.QuestionnaireRanking
import net.particify.arsnova.core4.questionnaire.answer.RawLeaderboardEntry
import net.particify.arsnova.core4.questionnaire.exception.ContentNotFoundException
import net.particify.arsnova.core4.user.AuthenticatedUser
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.security.access.PermissionEvaluator
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.Authentication
import org.springframework.security.core.context.SecurityContextHolder
import reactor.core.publisher.Flux
import reactor.core.publisher.Sinks
import reactor.test.StepVerifier

private val QUESTIONNAIRE_ID = UUID.randomUUID()
private val CONTENT_ID = UUID.randomUUID()
private val LOCALE = Locale.of("de")
private const val LIMIT = 5
private val VERIFY_TIMEOUT = Duration.ofSeconds(10)
private val POLL_INTERVAL = Duration.ofMillis(10)

class LeaderboardSubscriptionControllerTest {
  private val registry = Mockito.mock(LeaderboardFluxRegistry::class.java)
  private val leaderboardService = Mockito.mock(LeaderboardServiceImpl::class.java)
  private val permissionEvaluator = Mockito.mock(PermissionEvaluator::class.java)
  private val controller =
      LeaderboardSubscriptionController(registry, leaderboardService, permissionEvaluator)
  private val authentication = TestingAuthenticationToken("participant", null, "ROLE_USER")

  @BeforeEach
  fun authenticate() {
    SecurityContextHolder.getContext().authentication = authentication
  }

  @AfterEach
  fun clearAuthentication() {
    SecurityContextHolder.clearContext()
  }

  private fun ranking(entries: List<RawLeaderboardEntry>, readable: Boolean = true) =
      QuestionnaireRanking(entries, readable)

  private fun givenModerator(moderator: Boolean, subscriber: Authentication = authentication) {
    Mockito.`when`(
            permissionEvaluator.hasPermission(
                subscriber, QUESTIONNAIRE_ID, "Questionnaire", "moderate"))
        .thenReturn(moderator)
  }

  /** One shared ranking is handed to a moderator and a participant as each of them may read it. */
  @Test
  fun shouldGateEachSharedRankingForEachSubscriber() {
    val moderator = TestingAuthenticationToken("moderator", null, "ROLE_USER")
    givenModerator(true, moderator)
    val user = AuthenticatedUser(UUID.randomUUID(), setOf("USER"), false)
    val hidden = listOf(RawLeaderboardEntry(user.id, null, 500, 1, null))
    val shown = listOf(RawLeaderboardEntry(user.id, null, 1000, 1, null))
    val hiddenPage = LeaderboardPage(listOf(), null, 1)
    val shownPage = LeaderboardPage(listOf(), null, 2)
    val rankings = Sinks.many().multicast().directBestEffort<QuestionnaireRanking>()
    Mockito.`when`(registry.leaderboardFlux(QUESTIONNAIRE_ID, null)).thenReturn(rankings.asFlux())
    Mockito.`when`(leaderboardService.toPage(hidden, user.id, LIMIT, LOCALE, false))
        .thenReturn(hiddenPage)
    Mockito.`when`(leaderboardService.toPage(shown, user.id, LIMIT, LOCALE, false))
        .thenReturn(shownPage)
    val moderated = CopyOnWriteArrayList<LeaderboardPage>()
    val participated = CopyOnWriteArrayList<LeaderboardPage>()
    val subscriptions =
        listOf(moderator to moderated, authentication to participated).map { (subscriber, pages) ->
          controller
              .questionnaireLeaderboardUpdated(
                  QUESTIONNAIRE_ID, null, LIMIT, user, subscriber, LOCALE)
              .subscribe { pages.add(it) }
        }
    try {
      rankings.tryEmitNext(ranking(hidden, readable = false))
      awaitCondition { moderated.size == 1 }
      rankings.tryEmitNext(ranking(shown))
      awaitCondition { moderated.size == 2 && participated.size == 1 }
    } finally {
      subscriptions.forEach { it.dispose() }
    }
    Assertions.assertEquals(listOf(hiddenPage, shownPage), moderated)
    Assertions.assertEquals(listOf(shownPage), participated)
  }

  private fun awaitCondition(condition: () -> Boolean) {
    val deadline = System.nanoTime() + VERIFY_TIMEOUT.toNanos()
    while (!condition()) {
      Assertions.assertTrue(System.nanoTime() < deadline, "Timed out")
      Thread.sleep(POLL_INTERVAL)
    }
  }

  /**
   * The questionnaire can be unpublished, or its leaderboard disabled, while subscribed. That is
   * read along with the shared ranking, so no emission reads anything for the subscriber.
   */
  @Test
  fun shouldStopEmittingOnceLeaderboardIsNoLongerReadable() {
    val user = AuthenticatedUser(UUID.randomUUID(), setOf("USER"), false)
    val first = listOf(RawLeaderboardEntry(user.id, null, 500, 1, null))
    val second = listOf<RawLeaderboardEntry>()
    val firstPage = LeaderboardPage(listOf(), null, 1)
    Mockito.`when`(registry.leaderboardFlux(QUESTIONNAIRE_ID, null))
        .thenReturn(Flux.just(ranking(first), ranking(second, readable = false)))
    Mockito.`when`(leaderboardService.toPage(first, user.id, LIMIT, LOCALE, false))
        .thenReturn(firstPage)
    val updates =
        controller.questionnaireLeaderboardUpdated(
            QUESTIONNAIRE_ID, null, LIMIT, user, authentication, LOCALE)
    SecurityContextHolder.clearContext()

    StepVerifier.create(updates).expectNext(firstPage).verifyComplete()
    Mockito.verify(leaderboardService, Mockito.never())
        .toPage(second, user.id, LIMIT, LOCALE, false)
    Mockito.verify(permissionEvaluator)
        .hasPermission(authentication, QUESTIONNAIRE_ID, "Questionnaire", "moderate")
    Mockito.verifyNoMoreInteractions(permissionEvaluator)
  }

  /** Moderators see the leaderboard while participants may not, decided when subscribing. */
  @Test
  fun shouldKeepEmittingToAModeratorWhatParticipantsMayNotRead() {
    val user = AuthenticatedUser(UUID.randomUUID(), setOf("USER"), false)
    val entries = listOf(RawLeaderboardEntry(user.id, null, 500, 1, null))
    val page = LeaderboardPage(listOf(), null, 1)
    givenModerator(true)
    Mockito.`when`(registry.leaderboardFlux(QUESTIONNAIRE_ID, null))
        .thenReturn(Flux.just(ranking(entries, readable = false)))
    Mockito.`when`(leaderboardService.toPage(entries, user.id, LIMIT, LOCALE, false))
        .thenReturn(page)
    val updates =
        controller.questionnaireLeaderboardUpdated(
            QUESTIONNAIRE_ID, null, LIMIT, user, authentication, LOCALE)
    SecurityContextHolder.clearContext()

    StepVerifier.create(updates).expectNext(page).verifyComplete()
  }

  /**
   * Pins the accepted limitation documented at
   * [net.particify.arsnova.core4.questionnaire.questionnaire.api.isSubscriberModerating]: a
   * moderator demoted while subscribed keeps receiving what participants may not read until
   * subscribing again, since the role is decided at subscription only.
   */
  @Test
  fun shouldKeepEmittingToADemotedModeratorUntilResubscribedAsAccepted() {
    val user = AuthenticatedUser(UUID.randomUUID(), setOf("USER"), false)
    val entries = listOf(RawLeaderboardEntry(user.id, null, 500, 1, null))
    val page = LeaderboardPage(listOf(), null, 1)
    givenModerator(true)
    Mockito.`when`(registry.leaderboardFlux(QUESTIONNAIRE_ID, null))
        .thenReturn(Flux.just(ranking(entries, readable = false)))
    Mockito.`when`(leaderboardService.toPage(entries, user.id, LIMIT, LOCALE, false))
        .thenReturn(page)
    val subscribed =
        controller.questionnaireLeaderboardUpdated(
            QUESTIONNAIRE_ID, null, LIMIT, user, authentication, LOCALE)
    givenModerator(false)
    val resubscribed =
        controller.questionnaireLeaderboardUpdated(
            QUESTIONNAIRE_ID, null, LIMIT, user, authentication, LOCALE)
    SecurityContextHolder.clearContext()

    StepVerifier.create(subscribed).expectNext(page).verifyComplete()
    StepVerifier.create(resubscribed).verifyComplete()
  }

  @Test
  fun shouldCutEachSharedRankingToThePageOfTheSubscriber() {
    val user = AuthenticatedUser(UUID.randomUUID(), setOf("USER"), false)
    val first = listOf(RawLeaderboardEntry(user.id, null, 500, 1, null))
    val second = listOf<RawLeaderboardEntry>()
    val firstPage = LeaderboardPage(listOf(), null, 1)
    val secondPage = LeaderboardPage(listOf(), null, 0)
    Mockito.`when`(registry.leaderboardFlux(QUESTIONNAIRE_ID, CONTENT_ID))
        .thenReturn(Flux.just(ranking(first), ranking(second)))
    Mockito.`when`(leaderboardService.toPage(first, user.id, LIMIT, LOCALE, false))
        .thenReturn(firstPage)
    Mockito.`when`(leaderboardService.toPage(second, user.id, LIMIT, LOCALE, false))
        .thenReturn(secondPage)

    StepVerifier.create(
            controller.questionnaireLeaderboardUpdated(
                QUESTIONNAIRE_ID, CONTENT_ID, LIMIT, user, authentication, LOCALE))
        .expectNext(firstPage, secondPage)
        .verifyComplete()
  }

  /**
   * The emissions run without a security context, so whether the subscriber may see unpublished
   * results has to be decided when subscribing and applied to every page.
   */
  @Test
  fun shouldApplyTheResultVisibilityOfTheSubscriberToEveryPage() {
    val user = AuthenticatedUser(UUID.randomUUID(), setOf("USER"), false)
    val entries = listOf(RawLeaderboardEntry(user.id, null, 500, 1, null))
    val page = LeaderboardPage(listOf(), null, 1)
    Mockito.`when`(leaderboardService.maySeeUnpublishedResults(QUESTIONNAIRE_ID, CONTENT_ID))
        .thenReturn(true)
    Mockito.`when`(registry.leaderboardFlux(QUESTIONNAIRE_ID, CONTENT_ID))
        .thenReturn(Flux.just(ranking(entries), ranking(entries)))
    Mockito.`when`(leaderboardService.toPage(entries, user.id, LIMIT, LOCALE, true))
        .thenReturn(page)

    StepVerifier.create(
            controller.questionnaireLeaderboardUpdated(
                QUESTIONNAIRE_ID, CONTENT_ID, LIMIT, user, authentication, LOCALE))
        .expectNext(page, page)
        .verifyComplete()
    Mockito.verify(leaderboardService).maySeeUnpublishedResults(QUESTIONNAIRE_ID, CONTENT_ID)
  }

  @Test
  fun shouldRejectAContentOfAnotherQuestionnaireBeforeSubscribing() {
    Mockito.`when`(leaderboardService.requireContentOfQuestionnaire(QUESTIONNAIRE_ID, CONTENT_ID))
        .thenThrow(ContentNotFoundException(CONTENT_ID))
    Assertions.assertThrows(ContentNotFoundException::class.java) {
      controller.questionnaireLeaderboardUpdated(
          QUESTIONNAIRE_ID,
          CONTENT_ID,
          LIMIT,
          AuthenticatedUser(UUID.randomUUID(), setOf("USER"), false),
          authentication,
          LOCALE)
    }
    Mockito.verifyNoInteractions(registry)
  }
}
