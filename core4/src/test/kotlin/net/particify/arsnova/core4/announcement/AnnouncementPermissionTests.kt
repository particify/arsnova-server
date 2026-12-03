/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.announcement

import java.util.UUID
import net.particify.arsnova.core4.TestcontainersConfiguration
import net.particify.arsnova.core4.announcement.internal.api.AnnouncementMutationController
import net.particify.arsnova.core4.announcement.internal.api.AnnouncementQueryController
import net.particify.arsnova.core4.announcement.internal.api.CreateAnnouncementInput
import net.particify.arsnova.core4.questionnaire.executeAsCurrentUser
import net.particify.arsnova.core4.user.AuthenticatedUser
import net.particify.arsnova.core4.user.UserService
import net.particify.arsnova.core4.user.authenticationOf
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.data.domain.ScrollPosition
import org.springframework.graphql.ExecutionGraphQlService
import org.springframework.graphql.data.query.ScrollSubrange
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
class AnnouncementPermissionTests {
  @Autowired lateinit var announcementMutationController: AnnouncementMutationController
  @Autowired lateinit var announcementQueryController: AnnouncementQueryController
  @Autowired lateinit var graphQlService: ExecutionGraphQlService
  @Autowired lateinit var userService: UserService

  private val subrange = ScrollSubrange.create(ScrollPosition.offset(), null, true)
  private lateinit var foreignAnnouncement: Announcement
  private lateinit var sharedAnnouncement: Announcement

  @BeforeEach
  fun createAnnouncements() {
    authenticate(OWNER_ID)
    foreignAnnouncement = createAnnouncement(FOREIGN_ROOM_ID)
    sharedAnnouncement = createAnnouncement(SHARED_ROOM_ID)
  }

  @AfterEach
  fun clearAuthentication() {
    SecurityContextHolder.clearContext()
  }

  private fun authenticate(userId: UUID): AuthenticatedUser {
    val user = userService.loadUserById(userId)!!
    SecurityContextHolder.getContext().authentication = authenticationOf(user)
    return AuthenticatedUser.of(user)
  }

  private fun createAnnouncement(roomId: UUID): Announcement =
      announcementMutationController.createAnnouncement(
          CreateAnnouncementInput(roomId, "Announcement ${UUID.randomUUID()}", "Body"))

  @Test
  fun shouldRefuseRoomAnnouncementsToNonMember() {
    authenticate(OTHER_USER_ID)
    Assertions.assertThrows(AccessDeniedException::class.java) {
      announcementQueryController.announcementsByRoomId(FOREIGN_ROOM_ID, subrange)
    }
  }

  @Test
  fun shouldReturnRoomAnnouncementsToMember() {
    authenticate(OTHER_USER_ID)
    val ids =
        announcementQueryController.announcementsByRoomId(SHARED_ROOM_ID, subrange).content.map {
          it.id
        }
    Assertions.assertTrue(sharedAnnouncement.id in ids)
  }

  @Test
  fun shouldReturnAnnouncementsOfOwnRoomsAndMarkThemRead() {
    val user = authenticate(OTHER_USER_ID)
    val ids =
        announcementQueryController.announcementsForCurrentUser(user, subrange).content.map {
          it.id
        }
    Assertions.assertTrue(sharedAnnouncement.id in ids)
    Assertions.assertFalse(foreignAnnouncement.id in ids)

    val meta =
        announcementQueryController.announcementsMetaForCurrentUser(authenticate(OTHER_USER_ID))
    Assertions.assertEquals(0, meta.count)
    Assertions.assertNotNull(meta.readAt)
  }

  @Test
  fun shouldNotOfferAnnouncementsOfOtherUsers() {
    authenticate(OTHER_USER_ID)
    val response =
        graphQlService.executeAsCurrentUser(
            """{ announcementsByUserId(userId: "$OWNER_ID") { edges { node { id } } } }""")
    Assertions.assertFalse(response.errors.isEmpty())
    Assertions.assertNull(response.getData<Map<String, Any?>>())
  }
}
