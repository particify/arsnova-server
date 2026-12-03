/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.qna

import java.util.UUID
import net.particify.arsnova.core4.TestcontainersConfiguration
import net.particify.arsnova.core4.qna.internal.QnaRepository
import net.particify.arsnova.core4.qna.internal.api.PostSubscriptionController
import net.particify.arsnova.core4.user.UserService
import net.particify.arsnova.core4.user.authenticationOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.security.access.AccessDeniedException
import org.springframework.security.core.context.SecurityContextHolder
import org.springframework.test.context.ActiveProfiles

/** Accounts and rooms from the `dev` Liquibase fixtures. */
private val OWNER_ID = UUID.fromString("9c778494-9b52-424d-8c7f-f4936629facb")
private val OTHER_USER_ID = UUID.fromString("43389844-708b-469d-8d22-abdd2eb88777")

/** Owned by [OWNER_ID]; [OTHER_USER_ID] is not a member. */
private val FOREIGN_ROOM_ID = UUID.fromString("163bdf7d-a106-4b3d-9d72-00fff4cda386")

/** Owned by [OWNER_ID]; [OTHER_USER_ID] is a participant. */
private val SHARED_ROOM_ID = UUID.fromString("3f9cecb5-6dbf-45cc-b630-4af700d474b6")

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class QnaSubscriptionPermissionTests {
  @Autowired lateinit var postSubscriptionController: PostSubscriptionController
  @Autowired lateinit var qnaRepository: QnaRepository
  @Autowired lateinit var userService: UserService

  @AfterEach
  fun clearAuthentication() {
    SecurityContextHolder.clearContext()
  }

  private fun authenticate(userId: UUID) {
    val user = userService.loadUserById(userId)!!
    SecurityContextHolder.getContext().authentication = authenticationOf(user)
  }

  private fun createQna(roomId: UUID): UUID {
    authenticate(OWNER_ID)
    return checkNotNull(qnaRepository.save(Qna(roomId = roomId, state = QnaState.STARTED)).id)
  }

  @Test
  fun shouldRefusePostCountSummaryToNonMember() {
    val qnaId = createQna(FOREIGN_ROOM_ID)
    authenticate(OTHER_USER_ID)
    Assertions.assertThrows(AccessDeniedException::class.java) {
      postSubscriptionController.qnaPostCountSummary(qnaId)
    }
  }

  @Test
  fun shouldDeliverPostCountSummaryToMember() {
    val qnaId = createQna(SHARED_ROOM_ID)
    authenticate(OTHER_USER_ID)
    Assertions.assertNotNull(postSubscriptionController.qnaPostCountSummary(qnaId).blockFirst())
  }
}
