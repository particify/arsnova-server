/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.security.internal

import java.util.UUID
import java.util.concurrent.TimeUnit
import net.particify.arsnova.core4.TestcontainersConfiguration
import net.particify.arsnova.core4.user.AuthenticatedUser
import net.particify.arsnova.core4.user.internal.AUTHENTICATED_USERS_CACHE
import net.particify.arsnova.core4.user.internal.UserServiceImpl
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.cache.CacheManager
import org.springframework.cache.caffeine.CaffeineCache
import org.springframework.context.annotation.Import
import org.springframework.security.authentication.BadCredentialsException
import org.springframework.security.core.Authentication
import org.springframework.test.context.ActiveProfiles
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class UserJwtAuthenticationProviderTests {
  @Autowired lateinit var authenticationProvider: UserJwtAuthenticationProvider
  @Autowired lateinit var jwtUtils: JwtUtils
  @Autowired lateinit var userService: UserServiceImpl
  @Autowired lateinit var cacheManager: CacheManager
  @Autowired lateinit var transactionManager: PlatformTransactionManager

  @Test
  fun shouldAuthenticateWithTheAccountsAuthenticationData() {
    val userId = userService.createAccount().id!!
    val authentication = authenticate(userId)
    Assertions.assertEquals(
        AuthenticatedUser(userId, setOf("USER"), false), authentication.principal)
    Assertions.assertTrue(authentication.authorities.any { it.authority == "ROLE_USER" })
    Assertions.assertFalse(authentication.authorities.any { it.authority == "ROLE_VERIFIED" })
  }

  @Test
  fun shouldRejectADeletedAccount() {
    val userId = userService.createAccount().id!!
    authenticate(userId)
    userService.deleteById(userId)
    assertThrows<BadCredentialsException> { authenticate(userId) }
  }

  @Test
  fun shouldCacheTheAuthenticationDataForThirtySeconds() {
    val userId = userService.createAccount().id!!
    authenticate(userId)
    val cache = cacheManager.getCache(AUTHENTICATED_USERS_CACHE) as CaffeineCache
    Assertions.assertNotNull(cache.get(userId))
    Assertions.assertEquals(
        30L, cache.nativeCache.policy().expireAfterWrite().get().getExpiresAfter(TimeUnit.SECONDS))
  }

  @Test
  fun shouldEvictTheAuthenticationDataWhenOnlyTheRolesChange() {
    val userId = userService.createAccount().id!!
    authenticate(userId)
    TransactionTemplate(transactionManager).executeWithoutResult {
      userService.getUserById(userId).roles += userService.findRoleByName("ROOM_CREATOR")
    }
    val principal = authenticate(userId).principal as AuthenticatedUser
    Assertions.assertEquals(setOf("ROOM_CREATOR", "USER"), principal.roles)
  }

  private fun authenticate(userId: UUID): Authentication =
      authenticationProvider.authenticate(
          UserJwtAuthentication(jwtUtils.encodeJwt(userId.toString(), listOf())))
}
