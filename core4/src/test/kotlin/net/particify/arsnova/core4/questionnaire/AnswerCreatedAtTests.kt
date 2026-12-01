/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire

import java.time.Instant
import java.util.UUID
import net.particify.arsnova.core4.TestcontainersConfiguration
import net.particify.arsnova.core4.common.AuditMetadataUuidV7
import net.particify.arsnova.core4.questionnaire.answer.Answer
import net.particify.arsnova.core4.questionnaire.answer.AnswerRepository
import net.particify.arsnova.core4.questionnaire.answer.AnswerResultState
import net.particify.arsnova.core4.questionnaire.content.ContentServiceImpl
import net.particify.arsnova.core4.questionnaire.content.TextContentFormatData
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnaireServiceImpl
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnaireType
import net.particify.arsnova.core4.user.UserService
import net.particify.arsnova.core4.user.authenticationOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.context.ActiveProfiles

/** Owns [ROOM_ID] in the `dev` Liquibase fixtures. */
private val USER_ID = UUID.fromString("9c778494-9b52-424d-8c7f-f4936629facb")
private val ROOM_ID = UUID.fromString("3f9cecb5-6dbf-45cc-b630-4af700d474b6")
private val CREATED_AT = Instant.parse("2024-01-02T03:04:05.678Z")
/** A UUIDv7 whose timestamp is [CREATED_AT]. */
private val ANSWER_ID = UUID.fromString("018cc820-db2e-7000-8000-000000000001")

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class AnswerCreatedAtTests {
  @Autowired lateinit var answerRepository: AnswerRepository
  @Autowired lateinit var contentService: ContentServiceImpl
  @Autowired lateinit var jdbcTemplate: JdbcTemplate
  @Autowired lateinit var questionnaireService: QuestionnaireServiceImpl
  @Autowired lateinit var userService: UserService

  @AfterEach
  fun clearAuthentication() {
    SecurityContextHolder.clearContext()
  }

  /** An answer migrated from v3 is inserted long after the time its ID encodes. */
  @Test
  fun shouldStoreTheCreationTimeEncodedInTheId() {
    SecurityContextHolder.getContext().authentication =
        authenticationOf(userService.loadUserById(USER_ID)!!)
    val questionnaire =
        questionnaireService.create(
            ROOM_ID, "Answers ${UUID.randomUUID()}", QuestionnaireType.SURVEY)
    val content =
        contentService.create(
            questionnaire.id!!, "Text content", TextContentFormatData(false), null, true, null)
    val answer =
        answerRepository.saveAndFlush(
            Answer(
                id = ANSWER_ID,
                round = content.activeRound,
                result = AnswerResultState.NEUTRAL,
                auditMetadata = AuditMetadataUuidV7(createdBy = USER_ID)))

    val storedCreatedAt =
        jdbcTemplate.queryForObject(
            "SELECT created_at FROM questionnaire.answer WHERE id = ?",
            Instant::class.java,
            answer.id)
    Assertions.assertEquals(CREATED_AT, storedCreatedAt)
  }
}
