/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire

import java.util.UUID
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import net.particify.arsnova.core4.TestcontainersConfiguration
import net.particify.arsnova.core4.questionnaire.content.ChoiceContentFormatData
import net.particify.arsnova.core4.questionnaire.content.ContentServiceImpl
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnaireServiceImpl
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnaireType
import net.particify.arsnova.core4.user.UserService
import net.particify.arsnova.core4.user.authenticationOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.orm.ObjectOptimisticLockingFailureException
import org.springframework.security.core.Authentication
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

private val ROOM_ID = UUID.fromString("3f9cecb5-6dbf-45cc-b630-4af700d474b6")
private val USER_ID = UUID.fromString("9c778494-9b52-424d-8c7f-f4936629facb")
private const val TIMEOUT_SECONDS = 30L

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class ConcurrentContentCreationTests {
  @Autowired lateinit var contentService: ContentServiceImpl
  @Autowired lateinit var questionnaireService: QuestionnaireServiceImpl
  @Autowired lateinit var userService: UserService
  @Autowired lateinit var transactionManager: PlatformTransactionManager
  @Autowired lateinit var jdbcTemplate: JdbcTemplate

  @BeforeEach
  fun authenticateUser() {
    val user = userService.loadUserById(USER_ID)!!
    SecurityContextHolder.getContext().authentication = authenticationOf(user)
  }

  @AfterEach
  fun clearAuthentication() {
    SecurityContextHolder.clearContext()
  }

  private fun createContent(questionnaireId: UUID, body: String) =
      contentService.create(
          questionnaireId,
          body,
          ChoiceContentFormatData(listOf("A", "B"), listOf(0), false),
          null,
          true,
          null)

  /**
   * Creates a content in a transaction which only commits once the other one has created its
   * content as well, so both have read the questionnaire's contents before either one commits.
   */
  private fun createContentOverlapping(
      questionnaireId: UUID,
      body: String,
      barrier: CyclicBarrier,
      authentication: Authentication
  ) {
    SecurityContextHolder.getContext().authentication = authentication
    try {
      TransactionTemplate(transactionManager).executeWithoutResult {
        createContent(questionnaireId, body)
        barrier.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)
      }
    } finally {
      SecurityContextHolder.clearContext()
    }
  }

  private fun positionsOf(questionnaireId: UUID): List<Int?> =
      jdbcTemplate.queryForList(
          "SELECT position FROM questionnaire.content WHERE questionnaire_id = ? ORDER BY position",
          Int::class.java,
          questionnaireId)

  @Test
  fun shouldAssignDistinctPositionsToContentsCreatedConcurrently() {
    val questionnaire =
        questionnaireService.create(
            ROOM_ID, "Concurrent ${UUID.randomUUID()}", QuestionnaireType.SURVEY)
    createContent(questionnaire.id!!, "Existing")
    val authentication = SecurityContextHolder.getContext().authentication!!
    val barrier = CyclicBarrier(2)
    val executor = Executors.newFixedThreadPool(2)
    val results: List<Future<*>> =
        try {
          listOf("First", "Second").map { body ->
            executor.submit {
              createContentOverlapping(questionnaire.id!!, body, barrier, authentication)
            }
          }
        } finally {
          executor.shutdown()
        }
    Assertions.assertTrue(executor.awaitTermination(TIMEOUT_SECONDS * 2, TimeUnit.SECONDS))
    val failures = results.mapNotNull { result -> runCatching { result.get() }.exceptionOrNull() }
    val positions = positionsOf(questionnaire.id!!)
    Assertions.assertEquals(positions.distinct(), positions, "Duplicate content positions")
    Assertions.assertEquals(1, failures.size, "Exactly one creation should fail: $failures")
    Assertions.assertInstanceOf(
        ObjectOptimisticLockingFailureException::class.java, failures.single().cause)
  }
}
