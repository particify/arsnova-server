/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.qna

import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import net.particify.arsnova.core4.TestcontainersConfiguration
import net.particify.arsnova.core4.qna.internal.PostServiceImpl
import net.particify.arsnova.core4.qna.internal.QnaRepository
import net.particify.arsnova.core4.qna.internal.api.PostEventPublisher
import net.particify.arsnova.core4.user.User
import net.particify.arsnova.core4.user.authenticationOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate
import reactor.core.Disposable

/** Account from the `dev` Liquibase fixtures which owns [ROOM_ID]. */
private val OWNER_USER_ID = UUID.fromString("43389844-708b-469d-8d22-abdd2eb88777")

/** Room from the `dev` Liquibase fixtures which each test's Q&A is created in. */
private val ROOM_ID = UUID.fromString("659f7444-d5e3-41bc-b1c7-c1e3b085cd56")

private const val TIMEOUT_SECONDS = 10L

private const val EXTERNALIZATION_PROPERTY = "spring.modulith.events.externalization.enabled=false"

/** Covers Q&A events reaching the subscriptions only for changes which were committed. */
@SpringBootTest(properties = [EXTERNALIZATION_PROPERTY])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class PostEventPublishingTests {
  @Autowired lateinit var jdbcTemplate: JdbcTemplate
  @Autowired lateinit var postEventPublisher: PostEventPublisher
  @Autowired lateinit var postService: PostServiceImpl
  @Autowired lateinit var qnaRepository: QnaRepository
  @Autowired lateinit var transactionManager: PlatformTransactionManager

  private lateinit var qnaId: UUID
  private lateinit var subscription: Disposable
  private val created = LinkedBlockingQueue<Post>()

  /** Auditing takes the creator from the security context, and `created_by` is NOT NULL. */
  @BeforeEach
  fun createQna() {
    SecurityContextHolder.getContext().authentication = authenticationOf(User(id = OWNER_USER_ID))
    qnaId = checkNotNull(qnaRepository.save(Qna(roomId = ROOM_ID, state = QnaState.STARTED)).id)
    subscription =
        postEventPublisher.postCreatedFlux().filter { it.qna?.id == qnaId }.subscribe(created::add)
  }

  @AfterEach
  fun removeQna() {
    subscription.dispose()
    jdbcTemplate.update("DELETE FROM qna.post WHERE qna_id = ?", qnaId)
    jdbcTemplate.update("DELETE FROM qna.qna WHERE id = ?", qnaId)
    SecurityContextHolder.clearContext()
  }

  /**
   * The post-created events received until a sentinel arrives, published now on a thread without a
   * transaction. A subscriber gets the events in the order they were published, so nothing
   * published before the sentinel is still on its way.
   */
  private fun receivedSoFar(): List<Post> {
    val sentinel = Post(id = UUID.randomUUID(), qna = Qna(id = qnaId))
    val publisher = Thread { postEventPublisher.publishPostCreated(sentinel) }
    publisher.start()
    publisher.join()
    return generateSequence { created.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS) }
        .takeWhile { it.id != sentinel.id }
        .toList()
  }

  @Test
  fun shouldPublishPostCreatedOnCommit() {
    TransactionTemplate(transactionManager).executeWithoutResult {
      postService.create(qnaId, "Question", null)
      Assertions.assertEquals(emptyList<Post>(), receivedSoFar())
    }
    Assertions.assertEquals(1, receivedSoFar().size)
  }

  @Test
  fun shouldNotPublishPostCreatedOnRollback() {
    TransactionTemplate(transactionManager).executeWithoutResult {
      postService.create(qnaId, "Question", null)
      it.setRollbackOnly()
    }
    Assertions.assertEquals(emptyList<Post>(), receivedSoFar())
  }
}
