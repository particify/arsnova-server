/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.questionnaire.api

import java.time.Duration
import java.util.Optional
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import net.particify.arsnova.core4.questionnaire.questionnaire.Questionnaire
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnairePermissionEvaluator
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnaireRepository
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnaireServiceImpl
import net.particify.arsnova.core4.questionnaire.template.TemplatePermissionEvaluator
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.dao.TransientDataAccessResourceException
import org.springframework.security.access.PermissionEvaluator
import org.springframework.security.authentication.TestingAuthenticationToken
import org.springframework.security.core.Authentication
import reactor.core.publisher.Flux
import reactor.test.StepVerifier

private val SUBSCRIBED_ROOM_ID = UUID.randomUUID()
private val OTHER_ROOM_ID = UUID.randomUUID()
private val QUESTIONNAIRE_ID = UUID.randomUUID()
private val NO_EVENT_WINDOW = Duration.ofMillis(200)
private val VERIFY_TIMEOUT = Duration.ofSeconds(10)
private val POLL_INTERVAL = Duration.ofMillis(10)
private val READ_TIME = Duration.ofMillis(20)
private const val BURST = 20

class QuestionnaireSubscriptionControllerTest {
  private val eventPublisher = QuestionnaireEventPublisher()
  private val questionnaireServiceImpl = Mockito.mock(QuestionnaireServiceImpl::class.java)
  private val permissionEvaluator = Mockito.mock(PermissionEvaluator::class.java)
  private val authentication = TestingAuthenticationToken("participant", null, "ROLE_USER")
  private val moderator = TestingAuthenticationToken("moderator", null, "ROLE_USER")
  private val controller =
      QuestionnaireSubscriptionController(
          eventPublisher,
          questionnaireServiceImpl,
          QuestionnairePermissionEvaluator(
              Mockito.mock(QuestionnaireRepository::class.java),
              Mockito.mock(TemplatePermissionEvaluator::class.java)),
          permissionEvaluator)

  /** Emissions run without a security context, so nothing is decided for the subscriber on one. */
  private fun subscribe(subscriber: Authentication = authentication): Flux<Questionnaire> =
      controller.questionnaireUpdated(QUESTIONNAIRE_ID, subscriber)

  private fun givenQuestionnaire(published: Boolean): Questionnaire {
    val questionnaire =
        Questionnaire(id = QUESTIONNAIRE_ID, roomId = SUBSCRIBED_ROOM_ID, published = published)
    Mockito.`when`(questionnaireServiceImpl.findById(QUESTIONNAIRE_ID))
        .thenReturn(Optional.of(questionnaire))
    return questionnaire
  }

  /** The questionnaire can be unpublished while subscribed. */
  @Test
  fun shouldStopEmittingUpdatesOnceQuestionnaireIsNoLongerReadable() {
    val questionnaire = givenQuestionnaire(published = true)

    StepVerifier.create(subscribe())
        .expectSubscription()
        .then { eventPublisher.publishQuestionnaireUpdated(QUESTIONNAIRE_ID) }
        .expectNext(questionnaire)
        .then {
          questionnaire.published = false
          eventPublisher.publishQuestionnaireUpdated(QUESTIONNAIRE_ID)
        }
        .expectNoEvent(NO_EVENT_WINDOW)
        .thenCancel()
        .verify(VERIFY_TIMEOUT)

    Mockito.verify(permissionEvaluator)
        .hasPermission(authentication, QUESTIONNAIRE_ID, "Questionnaire", "moderate")
    Mockito.verifyNoMoreInteractions(permissionEvaluator)
  }

  @Test
  fun shouldEmitAnUnpublishedQuestionnaireToAModerator() {
    val questionnaire = givenQuestionnaire(published = false)
    givenModerator(true)

    StepVerifier.create(subscribe())
        .expectSubscription()
        .then { eventPublisher.publishQuestionnaireUpdated(QUESTIONNAIRE_ID) }
        .expectNext(questionnaire)
        .thenCancel()
        .verify(VERIFY_TIMEOUT)
  }

  /**
   * Pins the accepted limitation documented at [isSubscriberModerating]: a moderator demoted while
   * subscribed keeps receiving the unpublished questionnaire until subscribing again, since the
   * role is decided at subscription only.
   */
  @Test
  fun shouldKeepEmittingToADemotedModeratorUntilResubscribedAsAccepted() {
    val questionnaire = givenQuestionnaire(published = false)
    givenModerator(true)

    StepVerifier.create(subscribe())
        .expectSubscription()
        .then {
          givenModerator(false)
          eventPublisher.publishQuestionnaireUpdated(QUESTIONNAIRE_ID)
        }
        .expectNext(questionnaire)
        .thenCancel()
        .verify(VERIFY_TIMEOUT)

    StepVerifier.create(subscribe())
        .expectSubscription()
        .then { eventPublisher.publishQuestionnaireUpdated(QUESTIONNAIRE_ID) }
        .expectNoEvent(NO_EVENT_WINDOW)
        .thenCancel()
        .verify(VERIFY_TIMEOUT)
  }

  private fun givenModerator(moderator: Boolean, subscriber: Authentication = authentication) {
    Mockito.`when`(
            permissionEvaluator.hasPermission(
                subscriber, QUESTIONNAIRE_ID, "Questionnaire", "moderate"))
        .thenReturn(moderator)
  }

  /**
   * One read is shared by a moderator and a participant, and handed to each as they may read it.
   */
  @Test
  fun shouldGateOneSharedReadForEachSubscriber() {
    val questionnaire = givenQuestionnaire(published = false)
    givenModerator(true, moderator)
    val moderated = CopyOnWriteArrayList<Questionnaire>()
    val participated = CopyOnWriteArrayList<Questionnaire>()
    val subscriptions =
        listOf(
            subscribe(moderator).subscribe { moderated.add(it) },
            subscribe().subscribe { participated.add(it) })
    try {
      eventPublisher.publishQuestionnaireUpdated(QUESTIONNAIRE_ID)
      awaitSize(moderated, 1)
      questionnaire.published = true
      eventPublisher.publishQuestionnaireUpdated(QUESTIONNAIRE_ID)
      awaitSize(moderated, 2)
      awaitSize(participated, 1)
    } finally {
      subscriptions.forEach { it.dispose() }
    }
    Mockito.verify(questionnaireServiceImpl, Mockito.times(2)).findById(QUESTIONNAIRE_ID)
  }

  /**
   * Changes arriving while a read runs are coalesced, so a burst of them takes fewer reads than
   * changes, but the last read always follows the last change and emits the final state.
   */
  @Test
  fun shouldEndABurstOfChangesWithTheFinalState() {
    val name = AtomicReference<String>()
    val reads = AtomicInteger()
    Mockito.`when`(questionnaireServiceImpl.findById(QUESTIONNAIRE_ID)).thenAnswer {
      reads.incrementAndGet()
      Thread.sleep(READ_TIME)
      Optional.of(
          Questionnaire(
              id = QUESTIONNAIRE_ID,
              roomId = SUBSCRIBED_ROOM_ID,
              published = true,
              name = name.get()))
    }
    val received = CopyOnWriteArrayList<Questionnaire>()
    val subscription = subscribe().subscribe { received.add(it) }
    try {
      repeat(BURST) {
        name.set("Change $it")
        eventPublisher.publishQuestionnaireUpdated(QUESTIONNAIRE_ID)
      }
      awaitCondition { received.lastOrNull()?.name == "Change ${BURST - 1}" }
    } finally {
      subscription.dispose()
    }
    Assertions.assertTrue(reads.get() < BURST, "Reads: ${reads.get()}")
  }

  @Test
  fun shouldUnregisterOnceTheLastSubscriberHasLeft() {
    givenQuestionnaire(published = true)
    val first = subscribe().subscribe()
    val second = subscribe().subscribe()
    Assertions.assertTrue(controller.sharedUpdates.isRegistered(QUESTIONNAIRE_ID))

    first.dispose()
    Assertions.assertTrue(controller.sharedUpdates.isRegistered(QUESTIONNAIRE_ID))

    second.dispose()
    Assertions.assertFalse(controller.sharedUpdates.isRegistered(QUESTIONNAIRE_ID))
  }

  private fun awaitSize(received: List<Questionnaire>, size: Int) {
    awaitCondition { received.size >= size }
    Assertions.assertEquals(size, received.size)
  }

  private fun awaitCondition(condition: () -> Boolean) {
    val deadline = System.nanoTime() + VERIFY_TIMEOUT.toNanos()
    while (!condition()) {
      Assertions.assertTrue(System.nanoTime() < deadline, "Timed out")
      Thread.sleep(POLL_INTERVAL)
    }
  }

  /** A template is readable by its readers whether published or not. */
  @Test
  fun shouldEmitATemplateToItsReaders() {
    val template = Questionnaire(id = QUESTIONNAIRE_ID)
    Mockito.`when`(questionnaireServiceImpl.findById(QUESTIONNAIRE_ID))
        .thenReturn(Optional.of(template))

    StepVerifier.create(subscribe())
        .expectSubscription()
        .then { eventPublisher.publishQuestionnaireUpdated(QUESTIONNAIRE_ID) }
        .expectNext(template)
        .thenCancel()
        .verify(VERIFY_TIMEOUT)
  }

  @Test
  fun shouldShareOneReadPerChangeAmongAllSubscribers() {
    val questionnaire = givenQuestionnaire(published = true)
    val received = List(3) { CopyOnWriteArrayList<Questionnaire>() }
    val subscriptions = received.map { updates -> subscribe().subscribe { updates.add(it) } }
    try {
      eventPublisher.publishQuestionnaireUpdated(QUESTIONNAIRE_ID)
      received.forEach { awaitSize(it, 1) }
    } finally {
      subscriptions.forEach { it.dispose() }
    }
    Assertions.assertEquals(List(3) { listOf(questionnaire) }, received)
    Mockito.verify(questionnaireServiceImpl, Mockito.times(1)).findById(QUESTIONNAIRE_ID)
  }

  /** A failed read must not end the stream every subscriber of the questionnaire shares. */
  @Test
  fun shouldSkipAFailedReadAndKeepEmitting() {
    val questionnaire =
        Questionnaire(id = QUESTIONNAIRE_ID, roomId = SUBSCRIBED_ROOM_ID, published = true)
    Mockito.`when`(questionnaireServiceImpl.findById(QUESTIONNAIRE_ID))
        .thenThrow(TransientDataAccessResourceException("Connection lost"))
        .thenReturn(Optional.of(questionnaire))

    StepVerifier.create(subscribe())
        .expectSubscription()
        .then { eventPublisher.publishQuestionnaireUpdated(QUESTIONNAIRE_ID) }
        .expectNoEvent(NO_EVENT_WINDOW)
        .then { eventPublisher.publishQuestionnaireUpdated(QUESTIONNAIRE_ID) }
        .expectNext(questionnaire)
        .thenCancel()
        .verify(VERIFY_TIMEOUT)
  }

  @Test
  fun shouldEmitIdForChangeInSubscribedRoom() {
    StepVerifier.create(controller.questionnairesChanged(SUBSCRIBED_ROOM_ID))
        .expectSubscription()
        .then {
          eventPublisher.publishQuestionnairesChanged(
              Questionnaire(id = QUESTIONNAIRE_ID, roomId = SUBSCRIBED_ROOM_ID))
        }
        .expectNext(QUESTIONNAIRE_ID)
        .thenCancel()
        .verify(VERIFY_TIMEOUT)
  }

  @Test
  fun shouldNotEmitForChangeInOtherRoom() {
    StepVerifier.create(controller.questionnairesChanged(SUBSCRIBED_ROOM_ID))
        .expectSubscription()
        .then {
          eventPublisher.publishQuestionnairesChanged(
              Questionnaire(id = QUESTIONNAIRE_ID, roomId = OTHER_ROOM_ID))
        }
        .expectNoEvent(NO_EVENT_WINDOW)
        .thenCancel()
        .verify(VERIFY_TIMEOUT)
  }

  @Test
  fun shouldNotEmitForUnpersistedQuestionnaire() {
    StepVerifier.create(controller.questionnairesChanged(SUBSCRIBED_ROOM_ID))
        .expectSubscription()
        .then {
          eventPublisher.publishQuestionnairesChanged(Questionnaire(roomId = SUBSCRIBED_ROOM_ID))
        }
        .expectNoEvent(NO_EVENT_WINDOW)
        .thenCancel()
        .verify(VERIFY_TIMEOUT)
  }
}
