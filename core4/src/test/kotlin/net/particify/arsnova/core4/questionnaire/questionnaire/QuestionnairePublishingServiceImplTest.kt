/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.questionnaire

import java.util.Optional
import java.util.UUID
import net.particify.arsnova.core4.common.event.ReceivedEvents
import net.particify.arsnova.core4.common.exception.InvalidInputException
import net.particify.arsnova.core4.questionnaire.content.ChoiceContentFormatData
import net.particify.arsnova.core4.questionnaire.content.Content
import net.particify.arsnova.core4.questionnaire.content.ContentRepository
import net.particify.arsnova.core4.questionnaire.content.SlideContentFormatData
import net.particify.arsnova.core4.questionnaire.questionnaire.api.QuestionnaireEventPublisher
import net.particify.arsnova.core4.questionnaire.questionnaire.api.QuestionnairesChangedEvent
import net.particify.arsnova.core4.questionnaire.round.Round
import net.particify.arsnova.core4.questionnaire.round.RoundRepository
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito

private const val DURATION = 60

class QuestionnairePublishingServiceImplTest {
  private val contentRepository = Mockito.mock(ContentRepository::class.java)
  private val questionnaireRepository = Mockito.mock(QuestionnaireRepository::class.java)
  private val roundRepository = Mockito.mock(RoundRepository::class.java)
  private val questionnaireEventPublisher = QuestionnaireEventPublisher()
  private val publishingService =
      QuestionnairePublishingServiceImpl(
          contentRepository, questionnaireRepository, roundRepository, questionnaireEventPublisher)
  private val questionnaire =
      Questionnaire(
          id = UUID.randomUUID(),
          roomId = UUID.randomUUID(),
          publishingMode = QuestionnairePublishingMode.LIVE)
  private val receivedListChanges =
      ReceivedEvents(questionnaireEventPublisher.questionnairesChangedFlux()) {
        val sentinel = Questionnaire(id = UUID.randomUUID(), roomId = UUID.randomUUID())
        questionnaireEventPublisher.publishQuestionnairesChanged(sentinel)
        QuestionnairesChangedEvent(sentinel.roomId!!, sentinel.id!!)
      }
  private val listChanges: List<QuestionnairesChangedEvent>
    get() = receivedListChanges.get()

  @AfterEach
  fun unsubscribe() {
    receivedListChanges.close()
  }

  init {
    listOf("First", "Second", "Third").forEach {
      val content =
          Content(
              id = UUID.randomUUID(),
              questionnaire = questionnaire,
              body = it,
              formatData = ChoiceContentFormatData(listOf("A", "B"), null, false))
      questionnaire.contents.add(content)
      Mockito.`when`(contentRepository.findById(content.id!!)).thenReturn(Optional.of(content))
    }
    Mockito.`when`(roundRepository.save(Mockito.any(Round::class.java))).thenAnswer {
      it.arguments[0]
    }
    Mockito.`when`(contentRepository.save(Mockito.any(Content::class.java))).thenAnswer {
      it.arguments[0]
    }
    Mockito.`when`(questionnaireRepository.save(Mockito.any(Questionnaire::class.java)))
        .thenAnswer { it.arguments[0] }
    Mockito.`when`(questionnaireRepository.findById(questionnaire.id!!))
        .thenReturn(Optional.of(questionnaire))
  }

  @Test
  fun shouldReleaseUpToTheStartedContent() {
    val (first, second) = questionnaire.contents
    publishingService.startLiveContent(first.id!!)
    Assertions.assertSame(first, questionnaire.publishedUpToContent)
    publishingService.startLiveContent(second.id!!)
    Assertions.assertSame(second, questionnaire.publishedUpToContent)
    Assertions.assertSame(second.activeRound, questionnaire.activeRound)
  }

  @Test
  fun shouldKeepLaterContentsReleasedWhenStartingAnEarlierOne() {
    val (first, second, third) = questionnaire.contents
    publishingService.startLiveContent(third.id!!)
    publishingService.startLiveContent(first.id!!)
    Assertions.assertSame(third, questionnaire.publishedUpToContent)
    Assertions.assertSame(first.activeRound, questionnaire.activeRound)
    publishingService.startLiveContent(second.id!!)
    Assertions.assertSame(third, questionnaire.publishedUpToContent)
  }

  @Test
  fun shouldSignalListChangeOnlyWhenStartingContentExtendsReleasedRange() {
    val (first, second) = questionnaire.contents
    val expected = QuestionnairesChangedEvent(questionnaire.roomId!!, questionnaire.id!!)
    publishingService.startLiveContent(first.id!!)
    publishingService.startLiveContent(second.id!!)
    Assertions.assertEquals(listOf(expected, expected), listChanges)
    publishingService.startLiveContent(first.id!!)
    publishingService.startLiveContent(second.id!!)
    Assertions.assertEquals(2, listChanges.size)
  }

  @Test
  fun shouldSignalListChangeOnlyWhenPublishingUpToMovesReleasedRange() {
    val (first, second) = questionnaire.contents
    questionnaire.publishingMode = QuestionnairePublishingMode.UP_TO
    questionnaire.publishedUpToContent = first
    publishingService.publishUpToContent(questionnaire.id!!, first.id!!)
    Assertions.assertTrue(listChanges.isEmpty())
    publishingService.publishUpToContent(questionnaire.id!!, second.id!!)
    Assertions.assertEquals(
        listOf(QuestionnairesChangedEvent(questionnaire.roomId!!, questionnaire.id!!)), listChanges)
    publishingService.publishUpToContent(questionnaire.id!!, first.id!!)
    Assertions.assertEquals(2, listChanges.size)
  }

  @Test
  fun shouldRejectStoppingWithoutActiveRound() {
    Assertions.assertThrows(InvalidInputException::class.java) {
      publishingService.stopLiveContent(questionnaire.id!!)
    }
  }

  @Test
  fun shouldStopActiveRound() {
    val first = questionnaire.contents.first()
    publishingService.startLiveContent(first.id!!)
    publishingService.stopLiveContent(questionnaire.id!!)
    Assertions.assertSame(first.activeRound, questionnaire.activeRound)
  }

  @Test
  fun shouldRejectLiveCallsOutsideLiveMode() {
    val first = questionnaire.contents.first()
    QuestionnairePublishingMode.entries
        .filter { it != QuestionnairePublishingMode.LIVE }
        .forEach {
          questionnaire.publishingMode = it
          Assertions.assertThrows(InvalidInputException::class.java) {
            publishingService.startLiveContent(first.id!!)
          }
          Assertions.assertThrows(InvalidInputException::class.java) {
            publishingService.stopLiveContent(questionnaire.id!!)
          }
        }
  }

  @Test
  fun shouldRejectPublishingUpToInAllMode() {
    val first = questionnaire.contents.first()
    questionnaire.publishingMode = QuestionnairePublishingMode.ALL
    Assertions.assertThrows(InvalidInputException::class.java) {
      publishingService.publishUpToContent(questionnaire.id!!, first.id!!)
    }
  }

  @Test
  fun shouldPublishUpToInLiveMode() {
    val second = questionnaire.contents[1]
    publishingService.publishUpToContent(questionnaire.id!!, second.id!!)
    Assertions.assertSame(second, questionnaire.publishedUpToContent)
  }

  @Test
  fun shouldPresentSlideWithoutOpeningAnswering() {
    val questionnaire =
        Questionnaire(
            id = UUID.randomUUID(),
            roomId = UUID.randomUUID(),
            publishingMode = QuestionnairePublishingMode.LIVE)
    val slide =
        Content(
            id = UUID.randomUUID(),
            questionnaire = questionnaire,
            formatData = SlideContentFormatData(),
            duration = DURATION,
            activeRound = Round(closed = true))
    questionnaire.contents.add(slide)
    Mockito.`when`(contentRepository.findById(slide.id!!)).thenReturn(Optional.of(slide))

    val updated = publishingService.startLiveContent(slide.id!!)

    val round = updated.activeRound!!
    Assertions.assertSame(slide, updated.publishedUpToContent)
    Assertions.assertSame(slide.activeRound, round)
    Assertions.assertTrue(round.closed)
    Assertions.assertNull(round.answeringEndTime)
    Assertions.assertFalse(round.acceptsAnswers())
  }
}
