/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.onboarding

import java.util.UUID
import net.particify.arsnova.core4.TestcontainersConfiguration
import net.particify.arsnova.core4.onboarding.internal.OnboardingProperties
import net.particify.arsnova.core4.qna.QnaState
import net.particify.arsnova.core4.qna.internal.QnaRepository
import net.particify.arsnova.core4.questionnaire.content.ContentRepository
import net.particify.arsnova.core4.questionnaire.executeAsCurrentUser
import net.particify.arsnova.core4.questionnaire.questionnaire.Questionnaire
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnairePublishingMode
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnaireRepository
import net.particify.arsnova.core4.questionnaire.template.TemplateRepository
import net.particify.arsnova.core4.room.Room
import net.particify.arsnova.core4.room.internal.MembershipRepository
import net.particify.arsnova.core4.system.compat.LegacyConfigurationController
import net.particify.arsnova.core4.user.User
import net.particify.arsnova.core4.user.UserService
import net.particify.arsnova.core4.user.authenticationOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.context.properties.bind.Binder
import org.springframework.boot.context.properties.source.ConfigurationPropertySources
import org.springframework.boot.env.YamlPropertySourceLoader
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.core.io.ClassPathResource
import org.springframework.data.domain.ScrollPosition
import org.springframework.data.repository.findByIdOrNull
import org.springframework.graphql.ExecutionGraphQlService
import org.springframework.graphql.execution.ErrorType
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.json.JsonMapper

/** Published templates from the `dev` Liquibase fixtures. */
private const val QUIZ_TEMPLATE_ID = "27c824dc-032e-4deb-b2c9-852c77b3ea82"
private const val GERMAN_QUIZ_TEMPLATE_ID = "2f6fcfbd-e43b-4a26-9180-91c12dbb5d0c"
private const val SURVEY_TEMPLATE_ID = "3de229f6-5fe9-4a1f-960e-8216b8acc2b9"
private const val GERMAN_SURVEY_TEMPLATE_ID = "13373e29-bf06-4fb1-909f-aa6ec133f41f"

private const val MISSING_TEMPLATE_ID = "0b6f5e43-2f7a-4c41-9d4e-7f5b8a1c2d3e"

/** Room events reach RabbitMQ, which none of this depends on. */
private const val EXTERNALIZATION_PROPERTY = "spring.modulith.events.externalization.enabled=false"

@SpringBootTest(
    properties =
        [
            EXTERNALIZATION_PROPERTY,
            "onboarding.templates.qna.en=$QUIZ_TEMPLATE_ID",
            "onboarding.templates.quiz.de=$GERMAN_QUIZ_TEMPLATE_ID",
            "onboarding.templates.quiz.en=$QUIZ_TEMPLATE_ID",
            "onboarding.templates.quiz.fr=$MISSING_TEMPLATE_ID",
            "onboarding.templates.survey.de=$GERMAN_SURVEY_TEMPLATE_ID",
            "onboarding.templates.survey.en=$SURVEY_TEMPLATE_ID"])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class OnboardingTests {
  @Autowired lateinit var contentRepository: ContentRepository
  @Autowired lateinit var graphQlService: ExecutionGraphQlService
  @Autowired lateinit var jsonMapper: JsonMapper
  @Autowired lateinit var legacyConfigurationController: LegacyConfigurationController
  @Autowired lateinit var membershipRepository: MembershipRepository
  @Autowired lateinit var onboardingService: OnboardingService
  @Autowired lateinit var qnaRepository: QnaRepository
  @Autowired lateinit var questionnaireRepository: QuestionnaireRepository
  @Autowired lateinit var templateRepository: TemplateRepository
  @Autowired lateinit var transactionTemplate: TransactionTemplate
  @Autowired lateinit var userService: UserService

  private lateinit var owner: User

  @BeforeEach
  fun authenticateOwner() {
    owner = userService.loadUserById(userService.createAccount().id!!)!!
    SecurityContextHolder.getContext().authentication = authenticationOf(owner)
  }

  @AfterEach
  fun clearAuthentication() {
    SecurityContextHolder.clearContext()
  }

  private fun create(feature: OnboardingFeature, language: String): Room =
      onboardingService.createRoom(feature, language, "First steps", owner.id!!)

  private fun questionnairesOf(room: Room): List<Questionnaire> =
      questionnaireRepository.findByRoomIdOrderByName(room.id!!)

  private fun contentsOf(questionnaire: Questionnaire) =
      contentRepository
          .findByQuestionnaireIdOrderByPosition(questionnaire.id!!, ScrollPosition.offset())
          .toList()

  private fun ownedRoomIds() = membershipRepository.findIdsByIdUserIdAndIsOwner(owner.id!!)

  private fun setTemplatePublished(id: String, published: Boolean) {
    transactionTemplate.executeWithoutResult {
      templateRepository.findByIdOrNull(UUID.fromString(id))!!.published = published
    }
  }

  /** Runs [block] while the templates [ids] are unpublished, as if an author had withdrawn them. */
  private fun <T> withUnpublished(vararg ids: String, block: () -> T): T {
    ids.forEach { setTemplatePublished(it, false) }
    try {
      return block()
    } finally {
      ids.forEach { setTemplatePublished(it, true) }
    }
  }

  private fun createViaGraphQl(language: String) =
      graphQlService.executeAsCurrentUser(
          """
          mutation {
            createOnboardingRoom(
                input: { feature: SURVEY, language: "$language", name: "First steps" }) {
              id
            }
          }
          """
              .trimIndent())

  /** The role is what the token of a request grants an account allowed to create rooms. */
  private fun authenticateOwnerAsRoomCreator() {
    SecurityContextHolder.getContext().authentication =
        authenticationOf(owner, owner.authorities + SimpleGrantedAuthority("ROLE_ROOM_CREATOR"))
  }

  @Test
  fun shouldCopyTemplateUnpublishedWithProvenance() {
    val room = create(OnboardingFeature.QUIZ, "en")
    val questionnaire = questionnairesOf(room).single()
    val templateId = UUID.fromString(QUIZ_TEMPLATE_ID)
    Assertions.assertFalse(questionnaire.published)
    Assertions.assertEquals(templateId, questionnaire.sourceTemplateId)
    Assertions.assertEquals("Warm-up Quiz", questionnaire.name)
    val contents = contentsOf(questionnaire)
    Assertions.assertFalse(contents.isEmpty())
    Assertions.assertTrue(contents.all { it.sourceTemplateId == templateId })
  }

  /** The presenter publishes the series, then starts its first content. */
  @Test
  fun shouldStartQuizLiveWithLeaderboardAndNoContentPresented() {
    listOf("de", "en").forEach { language ->
      val questionnaire = questionnairesOf(create(OnboardingFeature.QUIZ, language)).single()
      val contents = contentsOf(questionnaire)
      Assertions.assertEquals(
          listOf(
              QuestionnairePublishingMode.LIVE, true, true, true, false, null, contents.first().id),
          listOf(
              questionnaire.publishingMode,
              questionnaire.statisticsPublished,
              questionnaire.correctOptionsPublished,
              questionnaire.leaderboardEnabled,
              questionnaire.published,
              questionnaire.activeRound,
              questionnaire.publishedUpToContent?.id),
          language)
      Assertions.assertTrue(contents.all { it.activeRound!!.closed }, language)
    }
  }

  /** The settings come from the type, not from how the template's author left them. */
  @Test
  fun shouldStartSurveyWithSettingsOfItsType() {
    listOf("de", "en").forEach { language ->
      val questionnaire = questionnairesOf(create(OnboardingFeature.SURVEY, language)).single()
      Assertions.assertEquals(
          listOf(QuestionnairePublishingMode.ALL, true, null, null, null),
          listOf(
              questionnaire.publishingMode,
              questionnaire.statisticsPublished,
              questionnaire.correctOptionsPublished,
              questionnaire.leaderboardEnabled,
              questionnaire.publishedUpToContent),
          language)
    }
  }

  @Test
  fun shouldCopyThreeContentsWithoutDurationPerStarter() {
    val contents =
        listOf(OnboardingFeature.QUIZ, OnboardingFeature.SURVEY).flatMap { feature ->
          listOf("de", "en").map { contentsOf(questionnairesOf(create(feature, it)).single()) }
        }
    Assertions.assertEquals(listOf(3, 3, 3, 3), contents.map { it.size })
    Assertions.assertEquals(listOf(null), contents.flatten().map { it.duration }.distinct())
  }

  @Test
  fun shouldCopyTemplateOfRequestedLanguage() {
    Assertions.assertEquals(
        listOf(GERMAN_QUIZ_TEMPLATE_ID, GERMAN_SURVEY_TEMPLATE_ID).map(UUID::fromString),
        listOf(OnboardingFeature.QUIZ, OnboardingFeature.SURVEY).map {
          questionnairesOf(create(it, "de")).single().sourceTemplateId
        })
  }

  @Test
  fun shouldFallBackToEnglishTemplate() {
    val room = create(OnboardingFeature.SURVEY, "fr")
    val questionnaire = questionnairesOf(room).single()
    Assertions.assertEquals(UUID.fromString(SURVEY_TEMPLATE_ID), questionnaire.sourceTemplateId)
  }

  @Test
  fun shouldCreateRoomWithStoppedQnaOnly() {
    val room = create(OnboardingFeature.QNA, "en")
    Assertions.assertEquals(listOf(room.id), ownedRoomIds().map { it.roomId })
    Assertions.assertEquals(QnaState.STOPPED, qnaRepository.findFirstByRoomId(room.id!!)?.state)
    Assertions.assertTrue(questionnairesOf(room).isEmpty())
  }

  @Test
  fun shouldCreateRoomOnlyForLiveFeedback() {
    val room = create(OnboardingFeature.LIVE_FEEDBACK, "en")
    Assertions.assertTrue(questionnairesOf(room).isEmpty())
  }

  /** The template configured for French does not exist. */
  @Test
  fun shouldFallBackToEnglishForMissingTemplate() {
    val questionnaire = questionnairesOf(create(OnboardingFeature.QUIZ, "fr")).single()
    Assertions.assertEquals(UUID.fromString(QUIZ_TEMPLATE_ID), questionnaire.sourceTemplateId)
  }

  @Test
  fun shouldFallBackToEnglishForUnpublishedTemplate() {
    val room = withUnpublished(GERMAN_QUIZ_TEMPLATE_ID) { create(OnboardingFeature.QUIZ, "de") }
    Assertions.assertEquals(
        UUID.fromString(QUIZ_TEMPLATE_ID), questionnairesOf(room).single().sourceTemplateId)
  }

  @Test
  fun shouldCreateRoomWithoutStarterIfNoTemplateIsUsable() {
    val rooms =
        withUnpublished(QUIZ_TEMPLATE_ID) {
          listOf("en", "fr").map { create(OnboardingFeature.QUIZ, it) }
        }
    Assertions.assertEquals(rooms.map { it.id }.toSet(), ownedRoomIds().map { it.roomId }.toSet())
    Assertions.assertTrue(rooms.all { questionnairesOf(it).isEmpty() })
  }

  /** Guards the `dev` profile's configuration against the fixtures it points at. */
  @Test
  fun shouldConfigurePublishedCc0TemplatesOfMatchingLanguageForDev() {
    val source =
        YamlPropertySourceLoader().load("dev", ClassPathResource("application-dev.yaml")).single()
    val templates =
        Binder(ConfigurationPropertySources.from(source).filterNotNull())
            .bind("onboarding", OnboardingProperties::class.java)
            .get()
            .templates
            .values
            .flatMap { it.entries }
    Assertions.assertFalse(templates.isEmpty())
    templates.forEach { (language, id) ->
      val template = templateRepository.findByIdOrNull(id)
      Assertions.assertEquals(
          listOf(true, "CC0-1.0", language),
          listOf(template?.published, template?.license?.id, template?.language),
          "Template $id")
    }
  }

  @Test
  fun shouldCreateRoomThroughGraphQl() {
    authenticateOwnerAsRoomCreator()
    val response = createViaGraphQl("de")
    Assertions.assertTrue(response.errors.isEmpty(), response.errors.toString())
    val roomId = UUID.fromString(response.field("createOnboardingRoom.id").getValue<String>()!!)
    Assertions.assertEquals(listOf(roomId), ownedRoomIds().map { it.roomId })
    Assertions.assertEquals(
        UUID.fromString(GERMAN_SURVEY_TEMPLATE_ID),
        questionnaireRepository.findByRoomIdOrderByName(roomId).single().sourceTemplateId)
  }

  @Test
  fun shouldRejectInvalidLanguageThroughGraphQl() {
    authenticateOwnerAsRoomCreator()
    val response = createViaGraphQl("xx")
    Assertions.assertEquals(listOf(ErrorType.BAD_REQUEST), response.errors.map { it.errorType })
    Assertions.assertTrue(ownedRoomIds().isEmpty())
  }

  /** Only features using a template are listed, so a template configured for another is ignored. */
  @Test
  fun shouldPublishTemplateLanguagesInUiSettings() {
    val onboarding = legacyConfigurationController.configuration().ui["onboarding"]
    Assertions.assertEquals(
        """{"templateLanguages":{"QUIZ":["de","en","fr"],"SURVEY":["de","en"]}}""",
        jsonMapper.writeValueAsString(onboarding))
  }
}
