/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.user.internal

import java.time.Instant
import java.util.UUID
import net.particify.arsnova.core4.user.User
import org.springframework.data.domain.Limit
import org.springframework.data.domain.PageRequest
import org.springframework.data.domain.ScrollPosition
import org.springframework.data.domain.Window
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query
import org.springframework.data.querydsl.QuerydslPredicateExecutor
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Suppress("TooManyFunctions")
interface UserRepository : JpaRepository<User, UUID>, QuerydslPredicateExecutor<User> {
  @Query("SELECT u FROM User u LEFT JOIN FETCH u.roles WHERE u.id = :id")
  fun findByIdOrNull(id: UUID): User?

  @Query("SELECT u FROM User u LEFT JOIN FETCH u.roles WHERE u.username = :username")
  fun findOneByUsername(username: String): User?

  @Query(
      "SELECT u FROM User u JOIN u.externalLogins el " +
          "WHERE el.providerId = :providerId AND el.externalId = :externalId")
  fun findOneByExternalLogin(providerId: UUID, externalId: String): User?

  fun findByDeletedAtBefore(
      deletedAtBefore: Instant,
      scrollPosition: ScrollPosition,
      limit: Limit
  ): Window<User>

  fun findByMailAddress(mailAddress: String): User?

  fun findByUsernameIsNullAndDeletedAtIsNullAndLastActivityAtBefore(
      lastActivityBefore: Instant,
      pageRequest: PageRequest
  ): List<User>

  fun findByUsernameNotNullAndDeletedAtIsNullAndLastActivityAtBefore(
      lastActivityBefore: Instant,
      pageRequest: PageRequest
  ): List<User>

  @Query(
      "SELECT u FROM User u " +
          "WHERE u.username IS NULL " +
          "AND u.deletedAt IS NULL " +
          "AND u.auditMetadata.createdAt < :createdAtBefore " +
          "AND (u.lastActivityAt IS NULL " +
          "OR u.lastActivityAt < cast(date_add(u.auditMetadata.createdAt, '1 day') as Instant))")
  fun findSingleVisitUnverifiedUsersCreatedAtLessThan(
      createdAtBefore: Instant,
      pageRequest: PageRequest
  ): List<User>

  fun countByUsernameIsNotNull(): Long

  fun countByUsernameIsNullAndUnverifiedMailAddressIsNotNull(): Long

  fun existsByMailAddress(mailAddress: String): Boolean

  fun existsByUsername(username: String): Boolean

  /**
   * Counts a verification attempt unless the limit has been reached or the code has expired, and
   * returns the number of updated rows. The attempt is committed on its own so that nothing rolls
   * it back, and the version is raised so that a copy loaded before cannot be saved over it.
   *
   * Without a surrounding transaction, the update runs in the persistence context a web request
   * keeps open, which still holds the user as loaded before. Clearing it makes the next lookup read
   * the updated row instead of returning that copy.
   */
  @Modifying(clearAutomatically = true)
  @Transactional(propagation = Propagation.REQUIRES_NEW)
  @Query(
      "UPDATE User u " +
          "SET u.verificationErrors = u.verificationErrors + 1, u.version = u.version + 1 " +
          "WHERE u.id = :id AND u.verificationErrors < :maxErrors AND u.verificationExpiresAt > :now")
  fun countVerificationAttempt(id: UUID, maxErrors: Int, now: Instant): Int
}
