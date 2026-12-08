/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.room.internal

import jakarta.transaction.Transactional
import java.security.SecureRandom
import java.time.Instant
import java.util.Locale
import java.util.UUID
import kotlin.math.pow
import net.particify.arsnova.core4.room.Membership
import net.particify.arsnova.core4.room.Room
import net.particify.arsnova.core4.room.RoomRole
import net.particify.arsnova.core4.room.RoomService
import net.particify.arsnova.core4.room.event.DemoRoomDuplicatedEvent
import net.particify.arsnova.core4.room.event.RoomCreatedEvent
import net.particify.arsnova.core4.room.event.RoomDeletedEvent
import net.particify.arsnova.core4.room.event.RoomDuplicatedEvent
import net.particify.arsnova.core4.room.exception.RoomNotFoundException
import net.particify.arsnova.core4.user.User
import net.particify.arsnova.core4.user.UserService
import org.springframework.context.ApplicationEventPublisher
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Service

@Service
class RoomServiceImpl(
    private val roomRepository: RoomRepository,
    private val roomUserAliasRepository: RoomUserAliasRepository,
    private val applicationEventPublisher: ApplicationEventPublisher,
    private val roomProperties: RoomProperties,
    private val userService: UserService
) : RoomService, RoomRepository by roomRepository {
  companion object {
    private val SHORT_ID_MAX: Int = (10.0.pow(Room.SHORT_ID_LENGTH) - 1).toInt()
  }

  private val secureRandom = SecureRandom()

  override fun getRoomById(id: UUID): Room {
    return roomRepository.findByIdOrNull(id) ?: throw RoomNotFoundException(id)
  }

  @Transactional
  override fun createRoom(name: String, ownerId: UUID): Room =
      create(Room(shortId = generateShortId(), name = name), ownerId)

  @Transactional
  fun create(room: Room, userId: UUID, isDuplication: Boolean = false): Room {
    val membership =
        Membership(
            room = room,
            user = User(id = userId),
            role = RoomRole.OWNER,
            lastActivityAt = Instant.now(),
        )
    room.userRoles.add(membership)
    val persistedRoom = save(room)
    applicationEventPublisher.publishEvent(RoomCreatedEvent(persistedRoom.id!!, isDuplication))
    return persistedRoom
  }

  @Transactional
  override fun deleteById(id: UUID) {
    applicationEventPublisher.publishEvent(RoomDeletedEvent(id))
    roomUserAliasRepository.deleteAllByRoomId(id)
    roomRepository.deleteById(id)
  }

  @Transactional
  fun duplicate(room: Room, newName: String, userId: UUID): Room {
    val newRoom = room.copy(generateShortId(), newName)
    val persistedRoom = create(newRoom, userId, true)
    applicationEventPublisher.publishEvent(RoomDuplicatedEvent(room.id!!, persistedRoom.id!!))
    return persistedRoom
  }

  @Transactional
  fun duplicateDemo(userId: UUID, locale: Locale): Room {
    val language = userService.getUserById(userId).language ?: locale.language
    val demoProperties =
        roomProperties.demo.find { it.language == language }
            ?: roomProperties.demo.firstOrNull()
            ?: throw RoomNotFoundException()
    val demoRoom = findOneByShortId(demoProperties.shortId) ?: throw RoomNotFoundException()
    val persistedRoom = duplicate(demoRoom, demoRoom.name!!, userId)
    applicationEventPublisher.publishEvent(DemoRoomDuplicatedEvent(persistedRoom.id!!))
    return persistedRoom
  }

  fun generateShortId(): Int {
    val shortId = secureRandom.nextInt(0, (SHORT_ID_MAX))
    if (countByShortId(shortId) == 0) {
      return shortId
    }
    return generateShortId()
  }

  @Deprecated(
      "Deprecated by base implementation", replaceWith = ReplaceWith("deleteAllInBatch(entities)"))
  override fun deleteInBatch(entities: Iterable<Room>) = roomRepository.deleteInBatch(entities)
}
