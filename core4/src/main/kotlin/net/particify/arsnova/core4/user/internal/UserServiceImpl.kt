/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.user.internal

import java.time.Instant
import java.util.UUID
import net.particify.arsnova.core4.common.AuditMetadata
import net.particify.arsnova.core4.user.AuthenticatedUser
import net.particify.arsnova.core4.user.Role
import net.particify.arsnova.core4.user.User
import net.particify.arsnova.core4.user.UserService
import net.particify.arsnova.core4.user.event.UserCreatedEvent
import net.particify.arsnova.core4.user.event.UserMarkedForDeletionEvent
import net.particify.arsnova.core4.user.exception.UserNotFoundException
import org.springframework.cache.annotation.Cacheable
import org.springframework.context.ApplicationEventPublisher
import org.springframework.security.core.userdetails.UsernameNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

private const val GHOST_USER_NAME = "__ghost_user__"

@Service
class UserServiceImpl(
    private val userRepository: UserRepository,
    private val roleRepository: RoleRepository,
    private val eventPublisher: ApplicationEventPublisher
) : UserService, UserRepository by userRepository {
  private val userRole = roleRepository.findByName("USER")

  override fun loadUserByUsername(username: String): User {
    return userRepository.findOneByUsername(username)
        ?: throw UsernameNotFoundException("Username $username not found.")
  }

  override fun loadUserById(id: UUID): User? {
    return userRepository.findByIdOrNull(id)
  }

  @Cacheable(AUTHENTICATED_USERS_CACHE, unless = "#result == null")
  override fun loadAuthenticatedUserById(id: UUID): AuthenticatedUser? {
    return userRepository.findByIdOrNull(id)?.let(AuthenticatedUser::of)
  }

  override fun getUserById(id: UUID): User {
    return userRepository.findByIdOrNull(id) ?: throw UserNotFoundException(id)
  }

  fun loadUserByProviderIdAndExternalId(providerId: UUID, externalId: String): User? {
    return userRepository.findOneByExternalLogin(providerId, externalId)
  }

  override fun markAnnouncementsReadForUserId(id: UUID) {
    val user = userRepository.findByIdOrNull(id) ?: throw UserNotFoundException(id)
    user.announcementsReadAt = Instant.now()
    userRepository.save(user)
  }

  override fun findRoleByName(name: String): Role {
    return roleRepository.findByName(name)
  }

  override fun createAccount(): User {
    val user = User(roles = mutableSetOf(userRole))
    val persistedUser = userRepository.save(user)
    eventPublisher.publishEvent(UserCreatedEvent(persistedUser.id!!))
    return persistedUser
  }

  @Transactional
  fun createForExternalLogin(user: User, externalLogin: ExternalLogin): User {
    // An account which already exists is one the login is attached to, so no account is created.
    val createsAccount = user.id == null
    externalLogin.user = user
    externalLogin.lastLoginAt = Instant.now()
    user.roles += userRole
    user.externalLogins += externalLogin
    val persistedUser = userRepository.save(user)
    if (createsAccount) {
      eventPublisher.publishEvent(UserCreatedEvent(persistedUser.id!!))
    }
    return persistedUser
  }

  @Transactional
  fun markAccountForDeletion(user: User): User {
    user.enabled = false
    user.deletedAt = Instant.now()
    val updatedUser = userRepository.save(user)
    eventPublisher.publishEvent(UserMarkedForDeletionEvent(updatedUser.id!!))
    return updatedUser
  }

  override fun updateLastActivityAt(user: User): User {
    user.lastActivityAt = Instant.now()
    return userRepository.save(user)
  }

  override fun invalidateToken(user: User): User {
    user.tokenVersion = user.tokenVersion!! + 1
    return userRepository.save(user)
  }

  @Transactional
  override fun getOrCreateGhostUser(): User {
    var user = userRepository.findOneByUsername(GHOST_USER_NAME)
    if (user == null) {
      // Setting createdAt explicitly to ensure this also works during v3 migrations.
      user =
          User(username = GHOST_USER_NAME, auditMetadata = AuditMetadata(createdAt = Instant.now()))
      user = userRepository.save(user)
    }
    return user
  }

  @Deprecated(
      "Deprecated by base implementation", replaceWith = ReplaceWith("deleteAllInBatch(entities)"))
  override fun deleteInBatch(entities: Iterable<User>) = userRepository.deleteInBatch(entities)
}
