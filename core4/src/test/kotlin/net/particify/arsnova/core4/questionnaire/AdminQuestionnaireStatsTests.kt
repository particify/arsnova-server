/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire

import java.util.UUID
import net.particify.arsnova.core4.TestcontainersConfiguration
import net.particify.arsnova.core4.questionnaire.answer.Answer
import net.particify.arsnova.core4.questionnaire.answer.AnswerRepository
import net.particify.arsnova.core4.questionnaire.answer.AnswerResultState
import net.particify.arsnova.core4.questionnaire.content.ChoiceContentFormatData
import net.particify.arsnova.core4.questionnaire.content.Content
import net.particify.arsnova.core4.questionnaire.content.ContentServiceImpl
import net.particify.arsnova.core4.questionnaire.content.SlideContentFormatData
import net.particify.arsnova.core4.questionnaire.questionnaire.Questionnaire
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnairePublishingMode
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnaireServiceImpl
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnaireType
import net.particify.arsnova.core4.questionnaire.template.Template
import net.particify.arsnova.core4.questionnaire.template.api.CreateQuestionnaireFromTemplateInput
import net.particify.arsnova.core4.questionnaire.template.api.CreateTemplateFromQuestionnaireInput
import net.particify.arsnova.core4.questionnaire.template.api.TemplateMutationController
import net.particify.arsnova.core4.user.UserService
import net.particify.arsnova.core4.user.authenticationOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.graphql.ExecutionGraphQlResponse
import org.springframework.graphql.ExecutionGraphQlService
import org.springframework.graphql.execution.ErrorType
import org.springframework.security.core.authority.SimpleGrantedAuthority
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.context.ActiveProfiles

/** Account and room from the `dev` Liquibase fixtures; the account owns the room. */
private val USER_ID = UUID.fromString("9c778494-9b52-424d-8c7f-f4936629facb")
private val ROOM_ID = UUID.fromString("3f9cecb5-6dbf-45cc-b630-4af700d474b6")

/** Another account from the `dev` Liquibase fixtures, which is no admin. */
private val NON_ADMIN_ID = UUID.fromString("43389844-708b-469d-8d22-abdd2eb88777")

private const val QUESTIONNAIRE = "adminQuestionnaireStats"
private const val CONTENT = "adminContentStats"
private const val ANSWER = "adminAnswerStats"
private const val TEMPLATE = "adminTemplateStats"

private const val STATS_QUERY =
    """
    {
      adminQuestionnaireStats {
        totalCount
        publishedCount
        fromTemplateCount
        countsByType { type count }
        countsByPublishingMode { mode count }
      }
      adminContentStats {
        totalCount
        countsByType { type count }
      }
      adminAnswerStats {
        totalCount
        countsByType { type count }
      }
      adminTemplateStats {
        totalCount
        contentCount
        countsByLanguage { language count }
        countsByLicense { license { id } count }
      }
    }
    """

/**
 * Other test classes share the schema, so these tests assert on changes of the statistics, never on
 * totals. All four queries are read together, and their fields are keyed `<query>.<field>`.
 */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AdminQuestionnaireStatsTests {
  @Autowired lateinit var answerRepository: AnswerRepository
  @Autowired lateinit var contentService: ContentServiceImpl
  @Autowired lateinit var graphQlService: ExecutionGraphQlService
  @Autowired lateinit var questionnaireService: QuestionnaireServiceImpl
  @Autowired lateinit var templateMutationController: TemplateMutationController
  @Autowired lateinit var userService: UserService

  @AfterEach
  fun clearAuthentication() {
    SecurityContextHolder.clearContext()
  }

  private fun authenticate(admin: Boolean) {
    val user = userService.loadUserById(if (admin) USER_ID else NON_ADMIN_ID)!!
    val extraRoles = listOf("ROLE_VERIFIED") + if (admin) listOf("ROLE_ADMIN") else listOf()
    SecurityContextHolder.getContext().authentication =
        authenticationOf(user, user.authorities + extraRoles.map(::SimpleGrantedAuthority))
  }

  private fun execute(): ExecutionGraphQlResponse =
      graphQlService.executeAsCurrentUser(STATS_QUERY.trimIndent())

  private fun stats(): Map<String, Any?> {
    val response = execute()
    Assertions.assertTrue(response.errors.isEmpty(), response.errors.toString())
    return listOf(QUESTIONNAIRE, CONTENT, ANSWER, TEMPLATE)
        .flatMap { query ->
          response.field(query).getValue<Map<String, Any?>>()!!.map { (field, value) ->
            "$query.$field" to value
          }
        }
        .toMap()
  }

  private fun createQuestionnaire(type: QuestionnaireType): Questionnaire =
      questionnaireService.create(ROOM_ID, "Stats ${UUID.randomUUID()}", type)

  private fun createChoiceContent(questionnaireId: UUID): Content =
      contentService.create(
          questionnaireId,
          "Pick one",
          ChoiceContentFormatData(listOf("A", "B"), null, false),
          null,
          true,
          null)

  private fun createTemplate(language: String = "en", licenseId: String? = "CC0-1.0"): Template {
    val questionnaire = createQuestionnaire(QuestionnaireType.SURVEY)
    createChoiceContent(questionnaire.id!!)
    return templateMutationController.createTemplateFromQuestionnaire(
        CreateTemplateFromQuestionnaireInput(
            attribution = null,
            description = null,
            language = language,
            licenseId = licenseId,
            name = "Stats template",
            questionnaireId = questionnaire.id!!,
            tagNames = listOf()))
  }

  @Test
  fun shouldCountRoomQuestionnairesWithTheirContentsAndAnswers() {
    authenticate(admin = true)
    val before = stats()
    val questionnaire = createQuestionnaire(QuestionnaireType.FLASHCARDS)
    questionnaire.published = true
    questionnaire.publishingMode = QuestionnairePublishingMode.UP_TO
    questionnaireService.save(questionnaire)
    val survey = createQuestionnaire(QuestionnaireType.SURVEY)
    createQuestionnaire(QuestionnaireType.QUIZ)
    val answered = createChoiceContent(survey.id!!)
    val abstained = createChoiceContent(survey.id!!)
    contentService.create(questionnaire.id!!, "Slide", SlideContentFormatData(), null, true, null)
    answerRepository.saveAndFlush(
        Answer(round = answered.activeRound, result = AnswerResultState.NEUTRAL))
    answerRepository.saveAndFlush(
        Answer(round = abstained.activeRound, result = AnswerResultState.ABSTAINED))

    val after = stats()
    assertIncrease(before, after, "$QUESTIONNAIRE.totalCount", 3)
    assertIncrease(before, after, "$QUESTIONNAIRE.publishedCount", 1)
    assertIncrease(before, after, "$QUESTIONNAIRE.fromTemplateCount", 0)
    assertIncrease(before, after, "$CONTENT.totalCount", 3)
    assertIncrease(before, after, "$ANSWER.totalCount", 2)
    assertCountIncrease(before, after, "$QUESTIONNAIRE.countsByType", "FLASHCARDS", 1)
    assertCountIncrease(before, after, "$QUESTIONNAIRE.countsByType", "SURVEY", 1)
    assertCountIncrease(before, after, "$QUESTIONNAIRE.countsByType", "QUIZ", 1)
    val byMode = "$QUESTIONNAIRE.countsByPublishingMode"
    assertCountIncrease(before, after, byMode, "ALL", 1, ::modeOf)
    assertCountIncrease(before, after, byMode, "UP_TO", 1, ::modeOf)
    assertCountIncrease(before, after, byMode, "LIVE", 1, ::modeOf)
    assertCountIncrease(before, after, "$CONTENT.countsByType", "CHOICE", 2)
    assertCountIncrease(before, after, "$CONTENT.countsByType", "SLIDE", 1)
    assertCountIncrease(before, after, "$ANSWER.countsByType", "CHOICE", 2)
  }

  /** A template's room-less questionnaire counts as the template, its contents as template ones. */
  @Test
  fun shouldCountTemplatesAndTheirRoomCopies() {
    authenticate(admin = true)
    val beforeTemplate = stats()
    val template = createTemplate()
    val afterTemplate = stats()
    assertIncrease(beforeTemplate, afterTemplate, "$TEMPLATE.totalCount", 1)
    assertIncrease(beforeTemplate, afterTemplate, "$QUESTIONNAIRE.totalCount", 1)
    assertIncrease(beforeTemplate, afterTemplate, "$CONTENT.totalCount", 1)
    assertIncrease(beforeTemplate, afterTemplate, "$TEMPLATE.contentCount", 1)
    assertIncrease(beforeTemplate, afterTemplate, "$QUESTIONNAIRE.fromTemplateCount", 0)

    templateMutationController.createQuestionnaireFromTemplate(
        CreateQuestionnaireFromTemplateInput("Copy ${UUID.randomUUID()}", ROOM_ID, template.id!!))
    val afterCopy = stats()
    assertIncrease(afterTemplate, afterCopy, "$TEMPLATE.totalCount", 0)
    assertIncrease(afterTemplate, afterCopy, "$QUESTIONNAIRE.totalCount", 1)
    assertIncrease(afterTemplate, afterCopy, "$CONTENT.totalCount", 1)
    assertIncrease(afterTemplate, afterCopy, "$TEMPLATE.contentCount", 0)
    assertIncrease(afterTemplate, afterCopy, "$QUESTIONNAIRE.fromTemplateCount", 1)
  }

  /** Only unpublished templates may lack a licence, and those count under a null licence. */
  @Test
  fun shouldCountTemplatesByLanguageAndLicense() {
    authenticate(admin = true)
    val before = stats()
    createTemplate(language = "de", licenseId = null)
    createTemplate(language = "en", licenseId = "CC0-1.0")
    createTemplate(language = "en", licenseId = "CC-BY-4.0")

    val after = stats()
    assertIncrease(before, after, "$TEMPLATE.totalCount", 3)
    val byLanguage = "$TEMPLATE.countsByLanguage"
    assertCountIncrease(before, after, byLanguage, "de", 1, ::languageOf)
    assertCountIncrease(before, after, byLanguage, "en", 2, ::languageOf)
    val byLicense = "$TEMPLATE.countsByLicense"
    assertCountIncrease(before, after, byLicense, null, 1, ::licenseIdOf)
    assertCountIncrease(before, after, byLicense, "CC0-1.0", 1, ::licenseIdOf)
    assertCountIncrease(before, after, byLicense, "CC-BY-4.0", 1, ::licenseIdOf)
  }

  @Test
  fun shouldRejectNonAdmins() {
    authenticate(admin = false)
    val response = execute()
    Assertions.assertEquals(
        setOf(QUESTIONNAIRE, CONTENT, ANSWER, TEMPLATE),
        response.errors.filter { it.errorType == ErrorType.FORBIDDEN }.map { it.path }.toSet(),
        response.errors.toString())
  }

  private fun assertIncrease(
      before: Map<String, Any?>,
      after: Map<String, Any?>,
      field: String,
      increase: Int
  ) {
    Assertions.assertEquals(before.getValue(field) as Int + increase, after.getValue(field), field)
  }

  @Suppress("LongParameterList")
  private fun assertCountIncrease(
      before: Map<String, Any?>,
      after: Map<String, Any?>,
      list: String,
      key: String?,
      increase: Int,
      keyOf: (Map<String, Any?>) -> Any? = { it["type"] },
  ) {
    Assertions.assertEquals(
        countOf(before, list, key, keyOf) + increase,
        countOf(after, list, key, keyOf),
        "$list $key")
  }

  private fun countOf(
      stats: Map<String, Any?>,
      list: String,
      key: String?,
      keyOf: (Map<String, Any?>) -> Any?
  ): Int {
    @Suppress("UNCHECKED_CAST") val entries = stats.getValue(list) as List<Map<String, Any?>>
    return entries.find { keyOf(it) == key }?.get("count") as Int? ?: 0
  }

  private fun modeOf(entry: Map<String, Any?>): Any? = entry["mode"]

  private fun languageOf(entry: Map<String, Any?>): Any? = entry["language"]

  private fun licenseIdOf(entry: Map<String, Any?>): Any? =
      (entry["license"] as Map<*, *>?)?.get("id")
}
