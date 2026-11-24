/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.user.internal

import jakarta.persistence.PostRemove
import jakarta.persistence.PostUpdate
import net.particify.arsnova.core4.user.User
import org.springframework.cache.CacheManager
import org.springframework.stereotype.Component
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager

const val AUTHENTICATED_USERS_CACHE = "authenticated-users"

/**
 * Evicts the cached authentication data of an account when the account changes, which includes a
 * change of its roles alone, since that increments its version. It is evicted again once the
 * transaction completes, so that a request reading the account in the meantime does not leave the
 * old data cached.
 */
@Component
class AuthenticatedUserCacheEviction(cacheManager: CacheManager) {
  private val cache =
      checkNotNull(cacheManager.getCache(AUTHENTICATED_USERS_CACHE)) {
        "No cache '$AUTHENTICATED_USERS_CACHE' configured"
      }

  @PostUpdate
  @PostRemove
  fun evict(user: User) {
    val id = user.id ?: return
    cache.evict(id)
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          object : TransactionSynchronization {
            override fun afterCompletion(status: Int) {
              cache.evict(id)
            }
          })
    }
  }
}
