/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.content.api

import graphql.GraphQLContext
import graphql.execution.DataFetcherResult
import jakarta.persistence.Tuple
import java.time.Duration
import java.util.Optional
import java.util.UUID
import net.particify.arsnova.core4.questionnaire.answer.AnswerRepository
import net.particify.arsnova.core4.questionnaire.answer.AnswerResultState
import net.particify.arsnova.core4.questionnaire.content.Content
import net.particify.arsnova.core4.questionnaire.content.ContentPermissionEvaluator
import net.particify.arsnova.core4.questionnaire.content.ContentRepository
import net.particify.arsnova.core4.questionnaire.questionnaire.Questionnaire
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnairePublishingMode
import net.particify.arsnova.core4.questionnaire.round.Round
import net.particify.arsnova.core4.questionnaire.round.api.AnswerChangedEvent
import net.particify.arsnova.core4.questionnaire.round.api.QuestionnaireSubscriptionProperties
import net.particify.arsnova.core4.questionnaire.round.api.RoundStatsEventPublisher
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.dao.TransientDataAccessResourceException
import org.springframework.security.access.PermissionEvaluator
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.context.SecurityContextHolder
import reactor.core.Disposable
import reactor.core.publisher.Flux
import reactor.test.StepVerifier

private val QUESTIONNAIRE_ID = UUID.randomUUID()

// A questionnaire without a room is a template, whose contents are visible to all of its readers.
private val ROOM_ID = UUID.randomUUID()

private val SAMPLE_INTERVAL = QuestionnaireSubscriptionProperties().sampleInterval
private val VERIFY_TIMEOUT = Duration.ofSeconds(10)

/**
 * Emissions run without the subscriber's security context, so each test clears it before the first
 * answer: the controller has to decide everything subscriber-specific at subscription.
 */
class ContentSubscriptionControllerTest {
  private val eventPublisher = RoundStatsEventPublisher()
  private val contentRepository = Mockito.mock(ContentRepository::class.java)
  private val answerRepository = Mockito.mock(AnswerRepository::class.java)
  private val permissionEvaluator = Mockito.mock(PermissionEvaluator::class.java)
  private val participant = TestingAuthenticationToken("participant", null, "ROLE_USER")
  private val moderator = TestingAuthenticationToken("moderator", null, "ROLE_USER")
  private val controller =
      ContentSubscriptionController(
          eventPublisher,
          ContentSnapshotReader(contentRepository, answerRepository),
          ContentPermissionEvaluator(contentRepository),
          permissionEvaluator,
          QuestionnaireSubscriptionProperties())
  private val questionnaire =
      Questionnaire(
          id = QUESTIONNAIRE_ID,
          roomId = ROOM_ID,
          published = true,
          publishingMode = QuestionnairePublishingMode.UP_TO)
  private val releasedContent = content(position = 0)
  private val unreleasedContent = content(position = 1)

  private fun content(position: Int): Content {
    val content =
        Content(id = UUID.randomUUID(), questionnaire = questionnaire, position = position)
    Mockito.`when`(contentRepository.findById(content.id!!)).thenReturn(Optional.of(content))
    return content
  }

  private fun contentUpdates(): Flux<Content> = subscribe().map { it.data!! }

  /** Subscribes as the current user, whose authentication the subscription is handed. */
  private fun subscribe(): Flux<DataFetcherResult<Content>> =
      controller.questionnaireContentUpdated(
          QUESTIONNAIRE_ID, SecurityContextHolder.getContext().authentication!!)

  @BeforeEach
  fun authenticate() {
    questionnaire.publishedUpToContent = releasedContent
    Mockito.`when`(
            permissionEvaluator.hasPermission(
                moderator, QUESTIONNAIRE_ID, "Questionnaire", "moderate"))
        .thenReturn(true)
    SecurityContextHolder.getContext().authentication = participant
  }

  @AfterEach
  fun clearAuthentication() {
    SecurityContextHolder.clearContext()
  }

  @Test
  fun shouldEmitReadableContentOnAnswer() {
    StepVerifier.withVirtualTime { contentUpdates() }
        .expectSubscription()
        .then {
          SecurityContextHolder.clearContext()
          publishAnswerChanged(releasedContent)
        }
        .expectNext(releasedContent)
        .thenCancel()
        .verify(VERIFY_TIMEOUT)
  }

  /** The presenter can answer, or ban a keyword of, a content not yet released to participants. */
  @Test
  fun shouldNotEmitUnreleasedContentToParticipant() {
    StepVerifier.withVirtualTime { contentUpdates() }
        .expectSubscription()
        .then {
          SecurityContextHolder.clearContext()
          publishAnswerChanged(unreleasedContent)
        }
        .expectNoEvent(SAMPLE_INTERVAL.multipliedBy(2))
        .thenCancel()
        .verify(VERIFY_TIMEOUT)
  }

  @Test
  fun shouldEmitUnreleasedContentToModerator() {
    SecurityContextHolder.getContext().authentication = moderator

    StepVerifier.withVirtualTime { contentUpdates() }
        .expectSubscription()
        .then {
          SecurityContextHolder.clearContext()
          publishAnswerChanged(unreleasedContent)
        }
        .expectNext(unreleasedContent)
        .thenCancel()
        .verify(VERIFY_TIMEOUT)
  }

  /**
   * Pins the accepted limitation documented at
   * [net.particify.arsnova.core4.questionnaire.questionnaire.api.isSubscriberModerating]: a
   * moderator demoted while subscribed keeps receiving what moderators see until subscribing again,
   * since the role is decided at subscription only.
   */
  @Test
  fun shouldKeepEmittingToADemotedModeratorUntilResubscribedAsAccepted() {
    SecurityContextHolder.getContext().authentication = moderator
    StepVerifier.withVirtualTime { contentUpdates() }
        .expectSubscription()
        .then {
          demote(moderator)
          SecurityContextHolder.clearContext()
          publishAnswerChanged(unreleasedContent)
        }
        .expectNext(unreleasedContent)
        .thenCancel()
        .verify(VERIFY_TIMEOUT)

    SecurityContextHolder.getContext().authentication = moderator
    StepVerifier.withVirtualTime { contentUpdates() }
        .expectSubscription()
        .then {
          SecurityContextHolder.clearContext()
          publishAnswerChanged(unreleasedContent)
        }
        .expectNoEvent(SAMPLE_INTERVAL.multipliedBy(2))
        .thenCancel()
        .verify(VERIFY_TIMEOUT)
  }

  private fun demote(authentication: TestingAuthenticationToken) {
    Mockito.`when`(
            permissionEvaluator.hasPermission(
                authentication, QUESTIONNAIRE_ID, "Questionnaire", "moderate"))
        .thenReturn(false)
  }

  /**
   * A content moved to another questionnaire keeps its computation, but whether the subscriber
   * moderates was decided for the questionnaire subscribed to, so it must not be applied to it.
   */
  @Test
  fun shouldNotEmitAContentMovedToAnotherQuestionnaire() {
    val moved =
        Content(
            id = unreleasedContent.id,
            questionnaire = Questionnaire(id = UUID.randomUUID(), roomId = UUID.randomUUID()),
            position = 0)
    Mockito.`when`(contentRepository.findById(unreleasedContent.id!!))
        .thenReturn(Optional.of(unreleasedContent), Optional.of(moved))
    SecurityContextHolder.getContext().authentication = moderator

    StepVerifier.withVirtualTime { contentUpdates() }
        .expectSubscription()
        .then {
          SecurityContextHolder.clearContext()
          publishAnswerChanged(unreleasedContent)
        }
        .expectNext(unreleasedContent)
        .then { publishAnswerChanged(unreleasedContent) }
        .expectNoEvent(SAMPLE_INTERVAL.multipliedBy(2))
        .thenCancel()
        .verify(VERIFY_TIMEOUT)
    Mockito.verify(contentRepository, Mockito.times(2)).findById(unreleasedContent.id!!)
  }

  /**
   * The released range can shrink, or the questionnaire be unpublished, while subscribed. The
   * permission is decided at subscription only, never for an emission.
   */
  @Test
  fun shouldStopEmittingContentOnceNoLongerReleased() {
    StepVerifier.withVirtualTime { contentUpdates() }
        .expectSubscription()
        .then {
          SecurityContextHolder.clearContext()
          publishAnswerChanged(releasedContent)
        }
        .expectNext(releasedContent)
        .then {
          questionnaire.publishedUpToContent = null
          publishAnswerChanged(releasedContent)
        }
        .expectNoEvent(SAMPLE_INTERVAL.multipliedBy(2))
        .thenCancel()
        .verify(VERIFY_TIMEOUT)

    Mockito.verify(permissionEvaluator)
        .hasPermission(participant, QUESTIONNAIRE_ID, "Questionnaire", "moderate")
    Mockito.verifyNoMoreInteractions(permissionEvaluator)
  }

  /** A subscriber joining on the same answer waits for the recomputation, see the next test. */
  @Test
  fun shouldShareOneComputationAmongSubscribers() {
    val second = mutableListOf<Content>()
    var secondSubscription: Disposable? = null
    StepVerifier.withVirtualTime { contentUpdates() }
        .expectSubscription()
        .then {
          secondSubscription = contentUpdates().subscribe { second.add(it) }
          publishAnswerChanged(releasedContent)
          publishAnswerChanged(releasedContent)
        }
        .expectNext(releasedContent)
        .thenAwait(SAMPLE_INTERVAL)
        .expectNext(releasedContent)
        .then { secondSubscription?.dispose() }
        .thenCancel()
        .verify(VERIFY_TIMEOUT)

    Assertions.assertEquals(listOf(releasedContent), second)
    Mockito.verify(contentRepository, Mockito.times(2)).findById(releasedContent.id!!)
  }

  /**
   * A late joiner is handed no content computed before it joined, but its joining calls for a
   * recomputation. The content is shared, so it has to pass the joiner's gate.
   */
  @Test
  fun shouldHandALateSubscriberTheRecomputedContentOnlyIfPermitted() {
    SecurityContextHolder.getContext().authentication = moderator
    val late = mutableListOf<Content>()
    var lateSubscription: Disposable? = null
    StepVerifier.withVirtualTime { contentUpdates() }
        .expectSubscription()
        .then { publishAnswerChanged(unreleasedContent) }
        .expectNext(unreleasedContent)
        .then {
          SecurityContextHolder.getContext().authentication = participant
          lateSubscription = contentUpdates().subscribe { late.add(it) }
          publishAnswerChanged(unreleasedContent)
          Assertions.assertEquals(emptyList<Content>(), late)
        }
        .thenAwait(SAMPLE_INTERVAL)
        .expectNext(unreleasedContent)
        .then {
          Assertions.assertEquals(emptyList<Content>(), late)
          questionnaire.publishedUpToContent = unreleasedContent
          publishAnswerChanged(unreleasedContent)
        }
        .thenAwait(SAMPLE_INTERVAL)
        .expectNext(unreleasedContent)
        .then { lateSubscription?.dispose() }
        .thenCancel()
        .verify(VERIFY_TIMEOUT)

    Assertions.assertEquals(listOf(unreleasedContent), late)
    Mockito.verify(contentRepository, Mockito.times(3)).findById(unreleasedContent.id!!)
  }

  /**
   * The content replayed to a late joiner was read at the last computation, so it carries the
   * release state of that moment. Withdrawing the release signals nothing, so the snapshot stays
   * until the next answer, and that answer is what joins a participant subscribed in the meantime.
   */
  @Test
  fun shouldNotHandALateSubscriberAContentWhoseReleaseWasWithdrawnSince() {
    val released = snapshot(releasedContent, released = true)
    val withdrawn = snapshot(releasedContent, released = false)
    Mockito.`when`(contentRepository.findById(releasedContent.id!!))
        .thenReturn(Optional.of(released), Optional.of(withdrawn))
    SecurityContextHolder.getContext().authentication = moderator
    val late = mutableListOf<Content>()
    StepVerifier.withVirtualTime { contentUpdates() }
        .expectSubscription()
        .then { publishAnswerChanged(releasedContent) }
        .expectNext(released)
        .then {
          SecurityContextHolder.getContext().authentication = participant
          contentUpdates()
              .subscribe { late.add(it) }
              .also { publishAnswerChanged(releasedContent) }
              .dispose()
        }
        .thenCancel()
        .verify(VERIFY_TIMEOUT)

    Assertions.assertEquals(emptyList<Content>(), late)
  }

  /** [content] as read from the database while it was released, or after that was withdrawn. */
  private fun snapshot(content: Content, released: Boolean): Content {
    val questionnaire =
        Questionnaire(
            id = QUESTIONNAIRE_ID,
            published = true,
            publishingMode = QuestionnairePublishingMode.UP_TO)
    val snapshot =
        Content(id = content.id, questionnaire = questionnaire, position = content.position)
    questionnaire.publishedUpToContent = if (released) snapshot else null
    return snapshot
  }

  @Test
  fun shouldSkipAContentWhichFailedToLoadAndKeepServingTheOthers() {
    SecurityContextHolder.getContext().authentication = moderator
    Mockito.`when`(contentRepository.findById(unreleasedContent.id!!))
        .thenThrow(TransientDataAccessResourceException("Connection lost"))
        .thenReturn(Optional.of(unreleasedContent))

    StepVerifier.withVirtualTime { contentUpdates() }
        .expectSubscription()
        .then {
          SecurityContextHolder.clearContext()
          publishAnswerChanged(unreleasedContent)
          publishAnswerChanged(releasedContent)
        }
        .expectNext(releasedContent)
        .then { publishAnswerChanged(unreleasedContent) }
        .expectNext(unreleasedContent)
        .thenCancel()
        .verify(VERIFY_TIMEOUT)
  }

  /** The statistics are read once with the content and cut to each subscriber when emitted. */
  @Test
  fun shouldHandTheStatisticsToTheResolversCutToTheSubscriber() {
    val round = Round(id = UUID.randomUUID())
    releasedContent.activeRound = round
    val counts =
        listOf(
            tuple(AnswerResultState.CORRECT, 2),
            tuple(AnswerResultState.WRONG, 1),
            tuple(AnswerResultState.ABSTAINED, 1))
    Mockito.`when`(answerRepository.countByRoundIdAndHiddenFalseGroupByResult(round.id!!))
        .thenReturn(counts)
    Mockito.`when`(answerRepository.findContentIdsWithAnswers(listOf(releasedContent.id!!)))
        .thenReturn(setOf(releasedContent.id!!))
    val moderated = mutableListOf<ContentStatistics>()
    SecurityContextHolder.getContext().authentication = moderator
    val moderatorSubscription = subscribe().subscribe { moderated.add(it.getStatistics()) }
    SecurityContextHolder.getContext().authentication = participant

    StepVerifier.withVirtualTime { subscribe().map { it.getStatistics() } }
        .expectSubscription()
        .then {
          SecurityContextHolder.clearContext()
          publishAnswerChanged(releasedContent)
        }
        // The moderator's subscription started the computation, so this one waits for the next.
        .thenAwait(SAMPLE_INTERVAL)
        .expectNext(ContentStatistics(null, null, null, true))
        .then {
          questionnaire.statisticsPublished = true
          questionnaire.correctOptionsPublished = true
          publishAnswerChanged(releasedContent)
        }
        .thenAwait(SAMPLE_INTERVAL)
        .expectNext(ContentStatistics(4, 1, 2, true))
        .then { moderatorSubscription.dispose() }
        .thenCancel()
        .verify(VERIFY_TIMEOUT)

    Assertions.assertEquals(ContentStatistics(4, 1, 2, true), moderated.first())
    Mockito.verify(answerRepository, Mockito.times(3))
        .countByRoundIdAndHiddenFalseGroupByResult(round.id!!)
  }

  private fun DataFetcherResult<Content>.getStatistics(): ContentStatistics =
      (localContext as GraphQLContext).get<ContentStatistics>(ContentStatistics.LOCAL_CONTEXT_KEY)!!

  private fun tuple(result: AnswerResultState, count: Long): Tuple {
    val tuple = Mockito.mock(Tuple::class.java)
    Mockito.`when`(tuple.get(0, AnswerResultState::class.java)).thenReturn(result)
    Mockito.`when`(tuple.get(1, Long::class.javaObjectType)).thenReturn(count)
    return tuple
  }

  private fun publishAnswerChanged(content: Content) {
    eventPublisher.publishAnswerChanged(
        AnswerChangedEvent(
            roundId = UUID.randomUUID(),
            contentId = content.id!!,
            questionnaireId = QUESTIONNAIRE_ID))
  }
}
