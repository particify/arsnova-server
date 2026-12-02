/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire

import jakarta.persistence.EntityManagerFactory
import java.util.UUID
import net.particify.arsnova.core4.TestcontainersConfiguration
import net.particify.arsnova.core4.questionnaire.content.ChoiceContentFormatData
import net.particify.arsnova.core4.questionnaire.content.ContentServiceImpl
import net.particify.arsnova.core4.questionnaire.questionnaire.Questionnaire
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnairePublishingServiceImpl
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnaireServiceImpl
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnaireType
import net.particify.arsnova.core4.room.RoomRole
import net.particify.arsnova.core4.room.internal.MembershipServiceImpl
import net.particify.arsnova.core4.user.User
import net.particify.arsnova.core4.user.UserService
import net.particify.arsnova.core4.user.authenticationOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.graphql.ExecutionGraphQlService
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.context.ActiveProfiles

/** Account and room from the `dev` Liquibase fixtures; the account owns the room. */
private val ROOM_ID = UUID.fromString("3f9cecb5-6dbf-45cc-b630-4af700d474b6")
private val OWNER_ID = UUID.fromString("9c778494-9b52-424d-8c7f-f4936629facb")

private const val SUBSCRIBERS = 5

/**
 * A questionnaire update is read once and shared by all subscribers, so the statements it takes do
 * not grow with the number of subscribers, whether they moderate the questionnaire or not. That
 * holds for the fields the webclient selects, which the document below mirrors.
 */
@SpringBootTest(properties = [SHORT_SAMPLE_INTERVAL_PROPERTY])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class QuestionnaireUpdateStatementTests {
  @Autowired lateinit var contentService: ContentServiceImpl
  @Autowired lateinit var entityManagerFactory: EntityManagerFactory
  @Autowired lateinit var graphQlService: ExecutionGraphQlService
  @Autowired lateinit var membershipService: MembershipServiceImpl
  @Autowired lateinit var publishingService: QuestionnairePublishingServiceImpl
  @Autowired lateinit var questionnaireService: QuestionnaireServiceImpl
  @Autowired lateinit var userService: UserService

  private lateinit var owner: User

  @BeforeEach
  fun setUp() {
    owner = userService.loadUserById(OWNER_ID)!!
    SecurityContextHolder.getContext().authentication = authenticationOf(owner)
  }

  @AfterEach
  fun tearDown() {
    SecurityContextHolder.clearContext()
  }

  @Test
  fun shouldTakeAsManyStatementsForManyModeratorsAsForOne() {
    val one = statementsPerUpdate(1) { owner }
    val many = statementsPerUpdate(SUBSCRIBERS) { owner }

    Assertions.assertEquals(one.total, many.total)
    Assertions.assertEquals(statementsPerUpdate(0) { owner }.sharedReads + 1, many.sharedReads)
  }

  @Test
  fun shouldTakeAsManyStatementsForManyParticipantsAsForOne() {
    val one = statementsPerUpdate(1, ::participant)
    val many = statementsPerUpdate(SUBSCRIBERS, ::participant)

    Assertions.assertEquals(one.total, many.total)
    Assertions.assertEquals(statementsPerUpdate(0, ::participant).sharedReads + 1, many.sharedReads)
  }

  private fun participant(): User {
    val participant = userService.createAccount()
    membershipService.join(ROOM_ID, participant, RoomRole.PARTICIPANT)
    return participant
  }

  /**
   * Counts the statements of an update and its delivery, see [UpdateStatementProbe]. The update
   * loads the questionnaire itself as well, so the shared read is told by comparing the loads with
   * those of an update nobody subscribed to.
   */
  private fun statementsPerUpdate(subscribers: Int, subscriber: () -> User): UpdateStatements {
    val questionnaire =
        questionnaireService.create(
            ROOM_ID, "Statements ${UUID.randomUUID()}", QuestionnaireType.QUIZ)
    questionnaireService.update(questionnaire.id!!, null, true, null, null, null, null)
    present(questionnaire)
    return UpdateStatementProbe(graphQlService, entityManagerFactory).measure(
        List(subscribers) { subscriber() },
        document(questionnaire),
        sharedReads = { it.loadsOf(Questionnaire::class) }) {
          update(questionnaire)
        }
  }

  /** Gives the questionnaire an active round and a released range to resolve. */
  private fun present(questionnaire: Questionnaire) {
    val content =
        contentService.create(
            questionnaire.id!!,
            "Choice content",
            ChoiceContentFormatData(listOf("A", "B"), listOf(0), false),
            null,
            true,
            null)
    publishingService.startLiveContent(content.id!!)
  }

  private fun update(questionnaire: Questionnaire) {
    questionnaireService.update(questionnaire.id!!, null, null, null, null, null, null)
  }

  private fun document(questionnaire: Questionnaire) =
      """
      subscription {
        questionnaireUpdated(questionnaireId: "${questionnaire.id}") {
          id
          publishingMode
          publishedUpToContent { id position }
          activeRound { id contentId roundNo closed started answeringEndTime answerable }
        }
      }
      """
          .trimIndent()
}
