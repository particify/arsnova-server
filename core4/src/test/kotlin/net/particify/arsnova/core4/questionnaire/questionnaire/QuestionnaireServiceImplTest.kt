/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.questionnaire

import java.time.Instant
import java.util.Optional
import java.util.UUID
import net.particify.arsnova.core4.common.exception.InvalidInputException
import net.particify.arsnova.core4.questionnaire.content.Content
import net.particify.arsnova.core4.questionnaire.content.ContentRepository
import net.particify.arsnova.core4.questionnaire.content.ContentServiceImpl
import net.particify.arsnova.core4.questionnaire.questionnaire.api.QuestionnaireEventPublisher
import net.particify.arsnova.core4.questionnaire.round.Round
import net.particify.arsnova.core4.questionnaire.round.RoundServiceImpl
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.mockito.Mockito
import org.springframework.context.ApplicationEventPublisher

private val QUESTIONNAIRE_ID = UUID.randomUUID()
private val ROOM_ID = UUID.randomUUID()

class QuestionnaireServiceImplTest {
  private val questionnaireRepository = Mockito.mock(QuestionnaireRepository::class.java)
  private val contentService = Mockito.mock(ContentServiceImpl::class.java)
  private val questionnaireService =
      QuestionnaireServiceImpl(
          questionnaireRepository,
          Mockito.mock(ApplicationEventPublisher::class.java),
          Mockito.mock(ContentRepository::class.java),
          Mockito.mock(RoundServiceImpl::class.java),
          QuestionnaireEventPublisher(),
          contentService)
  private val first = Content(id = UUID.randomUUID(), activeRound = Round())
  private val second = Content(id = UUID.randomUUID(), activeRound = Round())
  private val third = Content(id = UUID.randomUUID(), activeRound = Round())

  private fun givenQuestionnaire(mode: QuestionnairePublishingMode): Questionnaire {
    val questionnaire =
        Questionnaire(
            id = QUESTIONNAIRE_ID,
            roomId = UUID.randomUUID(),
            publishingMode = mode,
            contents = mutableListOf(first, second, third))
    Mockito.`when`(questionnaireRepository.findById(QUESTIONNAIRE_ID))
        .thenReturn(Optional.of(questionnaire))
    Mockito.`when`(questionnaireRepository.save(questionnaire)).thenReturn(questionnaire)
    return questionnaire
  }

  private fun changeMode(mode: QuestionnairePublishingMode) =
      questionnaireService.update(QUESTIONNAIRE_ID, null, null, mode, null, null, null)

  @Test
  fun shouldReleaseOnlyTheFirstContentWhenLeavingAllMode() {
    listOf(QuestionnairePublishingMode.UP_TO, QuestionnairePublishingMode.LIVE).forEach {
      givenQuestionnaire(QuestionnairePublishingMode.ALL)
      val updated = changeMode(it)
      Assertions.assertEquals(it, updated.publishingMode)
      Assertions.assertSame(first, updated.publishedUpToContent)
    }
  }

  @Test
  fun shouldKeepReleasedRangeWhenModeIsResent() {
    givenQuestionnaire(QuestionnairePublishingMode.UP_TO).publishedUpToContent = second
    Assertions.assertSame(
        second, changeMode(QuestionnairePublishingMode.UP_TO).publishedUpToContent)
  }

  @Test
  fun shouldOpenEveryRoundWithoutCountdownWhenLeavingLiveMode() {
    val now = Instant.now()
    listOf(first, second, third).forEach {
      it.activeRound!!.startAnswering(60, now)
      it.activeRound!!.stopAnswering(now)
    }
    givenQuestionnaire(QuestionnairePublishingMode.LIVE)
    changeMode(QuestionnairePublishingMode.ALL)
    listOf(first, second, third).forEach {
      val round = it.activeRound!!
      Assertions.assertFalse(round.closed)
      Assertions.assertNull(round.answeringEndTime)
      Assertions.assertNull(round.answeringPausedAt)
    }
  }

  @Test
  fun shouldLeaveRoundsAloneWhenSwitchingBetweenOtherModes() {
    val round = first.activeRound!!
    round.stopAnswering()
    givenQuestionnaire(QuestionnairePublishingMode.UP_TO)
    changeMode(QuestionnairePublishingMode.LIVE)
    Assertions.assertTrue(round.closed)
  }

  @Test
  fun shouldRejectBlankOrOverlongName() {
    givenQuestionnaire(QuestionnairePublishingMode.ALL)
    listOf("", " ", "x".repeat(Questionnaire.MAX_NAME_LENGTH + 1)).forEach { name ->
      Assertions.assertThrows(InvalidInputException::class.java) {
        questionnaireService.create(UUID.randomUUID(), name, QuestionnaireType.SURVEY)
      }
      Assertions.assertThrows(InvalidInputException::class.java) {
        questionnaireService.update(QUESTIONNAIRE_ID, name, null, null, null, null, null)
      }
      Assertions.assertThrows(InvalidInputException::class.java) {
        questionnaireService.duplicate(QUESTIONNAIRE_ID, name)
      }
    }
    Mockito.verify(questionnaireRepository, Mockito.never()).save(Mockito.any())
  }

  /**
   * A room's quiz without the settings its type starts with, whose copy records for each content
   * whether it was copied into a live questionnaire, since that decides how its round starts.
   */
  private fun givenCopyableQuiz(copiedLive: MutableList<Boolean>): Questionnaire {
    Mockito.`when`(questionnaireRepository.save(Mockito.any(Questionnaire::class.java)))
        .thenAnswer { invocation ->
          (invocation.arguments[0] as Questionnaire).also { it.id = it.id ?: UUID.randomUUID() }
        }
    // The elvis keeps Kotlin's null check off the matcher's placeholder.
    Mockito.`when`(
            contentService.duplicate(Mockito.any(Content::class.java) ?: first, Mockito.any()))
        .thenAnswer {
          val copy = it.arguments[1] as Questionnaire
          copiedLive.add(copy.isLive())
          Content(id = UUID.randomUUID()).also { content -> copy.contents.add(content) }
        }
    return Questionnaire(
        id = QUESTIONNAIRE_ID,
        roomId = ROOM_ID,
        type = QuestionnaireType.QUIZ,
        publishingMode = QuestionnairePublishingMode.ALL,
        statisticsPublished = false,
        correctOptionsPublished = false,
        leaderboardEnabled = false,
        contents = mutableListOf(first, second))
  }

  private fun settingsOf(questionnaire: Questionnaire) =
      listOf(
          questionnaire.publishingMode,
          questionnaire.statisticsPublished,
          questionnaire.correctOptionsPublished,
          questionnaire.leaderboardEnabled)

  @Test
  fun shouldKeepTheOriginalsSettingsInACopy() {
    val copiedLive = mutableListOf<Boolean>()
    val copy = questionnaireService.duplicate(givenCopyableQuiz(copiedLive), ROOM_ID, "Copy")
    Assertions.assertEquals(
        listOf(QuestionnairePublishingMode.ALL, false, false, false), settingsOf(copy))
    Assertions.assertNull(copy.publishedUpToContent)
    Assertions.assertEquals(listOf(false, false), copiedLive)
  }

  @Test
  fun shouldStartACopyWithTypeDefaultsWithItsTypesSettings() {
    val copiedLive = mutableListOf<Boolean>()
    val copy =
        questionnaireService.duplicateWithTypeDefaults(
            givenCopyableQuiz(copiedLive), ROOM_ID, "Copy")
    Assertions.assertEquals(
        listOf(QuestionnairePublishingMode.LIVE, true, true, true), settingsOf(copy))
    Assertions.assertEquals(copy.contents.first(), copy.publishedUpToContent)
    Assertions.assertEquals(listOf(true, true), copiedLive)
  }

  @Test
  fun shouldReleaseAllContentsOfASurveyCopyWithTypeDefaults() {
    val original = givenCopyableQuiz(mutableListOf())
    original.type = QuestionnaireType.SURVEY
    original.publishingMode = QuestionnairePublishingMode.LIVE
    original.correctOptionsPublished = true
    original.leaderboardEnabled = true
    val copy = questionnaireService.duplicateWithTypeDefaults(original, ROOM_ID, "Copy")
    Assertions.assertEquals(
        listOf(QuestionnairePublishingMode.ALL, true, null, null), settingsOf(copy))
    Assertions.assertNull(copy.publishedUpToContent)
  }

  /** A template copied into a room starts out as if it had been created there. */
  @Test
  fun shouldStartACopyWithTypeDefaultsWithTheSettingsOfANewQuestionnaire() {
    // Stubbed once: stubbing again would call the earlier answer with placeholder arguments.
    val original = givenCopyableQuiz(mutableListOf())
    QuestionnaireType.entries.forEach { type ->
      original.type = type
      val created = questionnaireService.create(ROOM_ID, "New", type)
      val copy = questionnaireService.duplicateWithTypeDefaults(original, ROOM_ID, "Copy")
      Assertions.assertEquals(settingsOf(created), settingsOf(copy), type.name)
    }
  }

  @Test
  fun shouldCreateWithTheSettingsOfItsType() {
    givenCopyableQuiz(mutableListOf())
    Assertions.assertEquals(
        mapOf(
            QuestionnaireType.MIXED to listOf(QuestionnairePublishingMode.ALL, true, true, null),
            QuestionnaireType.QUIZ to listOf(QuestionnairePublishingMode.LIVE, true, true, true),
            QuestionnaireType.SURVEY to listOf(QuestionnairePublishingMode.ALL, true, null, null),
            QuestionnaireType.FLASHCARDS to
                listOf(QuestionnairePublishingMode.ALL, null, null, null)),
        QuestionnaireType.entries.associateWith {
          settingsOf(questionnaireService.create(ROOM_ID, "New", it))
        })
  }

  @Test
  fun shouldOrderContentsAsListed() {
    givenQuestionnaire(QuestionnairePublishingMode.ALL)
    val updated =
        questionnaireService.updateContentOrder(
            QUESTIONNAIRE_ID, listOf(third.id!!, first.id!!, second.id!!))
    Assertions.assertEquals(listOf(third, first, second), updated.contents)
  }

  @Test
  fun shouldKeepUnlistedContentsInTheirOrderAfterListedOnes() {
    givenQuestionnaire(QuestionnairePublishingMode.ALL)
    val updated = questionnaireService.updateContentOrder(QUESTIONNAIRE_ID, listOf(third.id!!))
    Assertions.assertEquals(listOf(third, first, second), updated.contents)
  }
}
