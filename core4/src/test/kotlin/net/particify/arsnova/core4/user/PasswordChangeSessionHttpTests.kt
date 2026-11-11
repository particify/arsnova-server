/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.user

import jakarta.servlet.http.Cookie
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import net.particify.arsnova.core4.TestcontainersConfiguration
import net.particify.arsnova.core4.security.REFRESH_TOKEN_COOKIE
import net.particify.arsnova.core4.security.internal.JwtUtils
import net.particify.arsnova.core4.user.internal.LocalUserServiceImpl
import net.particify.arsnova.core4.user.internal.UserServiceImpl
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.MvcResult
import org.springframework.test.web.servlet.ResultActions
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import tools.jackson.databind.json.JsonMapper

// Random, so that the password policy accepts them.
private const val OLD_PASSWORD = "sXQodP0UYeGQXuXE"
private const val NEW_PASSWORD = "Qm7vTz2KpW9xLc4R"
private const val VERIFICATION_CODE = 123456

/**
 * A changed password ends the sessions obtained with the previous one, which a refresh with a
 * cookie issued before the change shows. Setting a first password replaces no credential, so it
 * ends no session.
 */
@SpringBootTest
@ActiveProfiles("test")
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration::class)
class PasswordChangeSessionHttpTests {
  @Autowired lateinit var mockMvc: MockMvc
  @Autowired lateinit var localUserService: LocalUserServiceImpl
  @Autowired lateinit var userService: UserServiceImpl
  @Autowired lateinit var passwordEncoder: PasswordEncoder
  @Autowired lateinit var jwtUtils: JwtUtils
  @Autowired lateinit var jsonMapper: JsonMapper

  @Test
  fun shouldEndSessionOnPasswordReset() {
    val mailAddress = localAccount(verificationActive = true)
    val cookie = login(mailAddress)
    refresh(cookie).andExpect(status().isOk())
    localUserService.completePasswordReset(reload(mailAddress), NEW_PASSWORD, VERIFICATION_CODE)
    refresh(cookie).andExpect(status().isUnauthorized())
  }

  @Test
  fun shouldEndSessionOnPasswordChange() {
    val mailAddress = localAccount()
    val cookie = login(mailAddress)
    refresh(cookie).andExpect(status().isOk())
    localUserService.updatePassword(reload(mailAddress), OLD_PASSWORD, NEW_PASSWORD)
    refresh(cookie).andExpect(status().isUnauthorized())
  }

  /** The setup flow completes like a reset, but on an account without a password. */
  @Test
  fun shouldKeepSessionOnPasswordSetup() {
    val cookie = guestAccount()
    val user = userService.loadUserById(userIdOf(cookie))!!
    user.mailAddress = "password-setup-${UUID.randomUUID()}@example.com"
    startVerification(user)
    val account = userService.save(user)
    localUserService.completePasswordReset(account, NEW_PASSWORD, VERIFICATION_CODE)
    refresh(cookie).andExpect(status().isOk())
  }

  /** An invitation and a claimed account set their first password with the verification. */
  @Test
  fun shouldKeepSessionOnPasswordSetWithMailVerification() {
    val cookie = guestAccount()
    val user = userService.loadUserById(userIdOf(cookie))!!
    user.unverifiedMailAddress = "mail-verification-${UUID.randomUUID()}@example.com"
    startVerification(user)
    val account = userService.save(user)
    localUserService.completeMailVerification(account, VERIFICATION_CODE, NEW_PASSWORD)
    refresh(cookie).andExpect(status().isOk())
  }

  private fun localAccount(verificationActive: Boolean = false): String {
    val mailAddress = "password-change-${UUID.randomUUID()}@example.com"
    val user =
        User(
            username = mailAddress,
            mailAddress = mailAddress,
            password = passwordEncoder.encode(OLD_PASSWORD))
    if (verificationActive) startVerification(user)
    userService.save(user)
    return mailAddress
  }

  private fun startVerification(user: User) {
    user.verificationCode = VERIFICATION_CODE
    user.verificationExpiresAt = Instant.now().plus(1, ChronoUnit.HOURS)
  }

  /** Each login and refresh records the activity, so a copy held across one is outdated. */
  private fun reload(mailAddress: String) = userService.findByMailAddress(mailAddress)!!

  private fun login(mailAddress: String): Cookie {
    val body = "{\"username\":\"$mailAddress\",\"password\":\"$OLD_PASSWORD\"}"
    val request =
        post("/auth/login")
            .with(user("challenge").roles("CHALLENGE_SOLVED"))
            .contentType(MediaType.APPLICATION_JSON)
            .content(body)
    return refreshCookieOf(mockMvc.perform(request).andExpect(status().isOk()).andReturn())
  }

  private fun guestAccount(): Cookie {
    val request = post("/auth/guest-account").with(user("challenge").roles("CHALLENGE_SOLVED"))
    return refreshCookieOf(mockMvc.perform(request).andExpect(status().isOk()).andReturn())
  }

  private fun refresh(cookie: Cookie): ResultActions =
      mockMvc.perform(post("/auth/refresh").cookie(cookie))

  /** Adding a cookie deletes the one of the other policy, which a browser does not send back. */
  private fun refreshCookieOf(result: MvcResult): Cookie =
      result.response.cookies.single { it.name == REFRESH_TOKEN_COOKIE && it.maxAge != 0 }

  private fun userIdOf(cookie: Cookie): UUID {
    val result = refresh(cookie).andExpect(status().isOk()).andReturn()
    val token = jsonMapper.readTree(result.response.contentAsString).get("accessToken").asString()
    return UUID.fromString(jwtUtils.decodeJwt(token).subject)
  }
}
