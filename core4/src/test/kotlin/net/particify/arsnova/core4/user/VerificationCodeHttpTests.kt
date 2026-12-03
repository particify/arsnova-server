/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.user

import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import net.particify.arsnova.core4.TestcontainersConfiguration
import net.particify.arsnova.core4.security.internal.CHALLENGE_SOLVED_ROLE
import net.particify.arsnova.core4.security.internal.JwtUtils
import net.particify.arsnova.core4.user.internal.UserRepository
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.context.ActiveProfiles
import tools.jackson.databind.JsonNode
import tools.jackson.databind.json.JsonMapper

private const val CODE = 123456
private const val WRONG_CODE = 654321
private const val NEW_PASSWORD = "sXQodP0UYeGQXuXE"

/**
 * Completes verifications through a running server, so that the persistence context a request holds
 * on to is the one the service works with.
 */
abstract class VerificationCodeHttpTestSupport {
  @LocalServerPort var port: Int = 0
  @Autowired lateinit var jwtUtils: JwtUtils
  @Autowired lateinit var jsonMapper: JsonMapper
  @Autowired lateinit var userRepository: UserRepository
  @Autowired lateinit var userService: UserService
  @Autowired lateinit var passwordEncoder: PasswordEncoder

  private val client = HttpClient.newHttpClient()

  @Test
  fun shouldResetPasswordAfterWrongAttempt() {
    val mailAddress = "reset-${UUID.randomUUID()}@example.com"
    userRepository.save(
        User(
            mailAddress = mailAddress,
            password = passwordEncoder.encode("previous-password"),
            verificationCode = CODE,
            verificationExpiresAt = expiresAt()))
    assertInvalidCode(postAsChallenge(resetPassword(mailAddress, WRONG_CODE)))
    assertNoErrors(postAsChallenge(resetPassword(mailAddress, CODE)))
    val user = userRepository.findByMailAddress(mailAddress)!!
    Assertions.assertTrue(passwordEncoder.matches(NEW_PASSWORD, user.password))
    Assertions.assertNull(user.verificationCode)
  }

  @Test
  fun shouldVerifyMailAddressUnauthenticatedAfterWrongAttempt() {
    val mailAddress = "invited-${UUID.randomUUID()}@example.com"
    val userId =
        userRepository
            .save(
                User(
                    unverifiedMailAddress = mailAddress,
                    verificationCode = CODE,
                    verificationExpiresAt = expiresAt()))
            .id!!
    assertInvalidCode(postAsChallenge(verifyUnauthenticated(userId, WRONG_CODE)))
    assertNoErrors(postAsChallenge(verifyUnauthenticated(userId, CODE)))
    val user = userRepository.findByIdOrNull(userId)!!
    Assertions.assertEquals(mailAddress, user.mailAddress)
    Assertions.assertTrue(passwordEncoder.matches(NEW_PASSWORD, user.password))
  }

  @Test
  fun shouldVerifyMailAddressAfterWrongAttempt() {
    val mailAddress = "verified-${UUID.randomUUID()}@example.com"
    val account = userService.createAccount()
    account.unverifiedMailAddress = mailAddress
    account.verificationCode = CODE
    account.verificationExpiresAt = expiresAt()
    val user = userRepository.save(account)
    val token = jwtUtils.encodeJwt(user.id.toString(), user.roles.map { it.name!! })
    assertInvalidCode(post(token, verify(WRONG_CODE)))
    assertNoErrors(post(token, verify(CODE)))
    Assertions.assertEquals(mailAddress, userRepository.findByIdOrNull(user.id!!)!!.mailAddress)
  }

  private fun expiresAt() = Instant.now().plus(1, ChronoUnit.HOURS)

  private fun resetPassword(mailAddress: String, code: Int) =
      """mutation { resetUserPassword(mailAddress: "$mailAddress", password: "$NEW_PASSWORD",
        verificationCode: "$code") { id } }"""

  private fun verifyUnauthenticated(userId: UUID, code: Int) =
      """mutation { verifyUserMailAddressUnauthenticated(verificationCode: "$code",
        userId: "$userId", password: "$NEW_PASSWORD") { id } }"""

  private fun verify(code: Int) =
      """mutation { verifyUserMailAddress(verificationCode: "$code") { id } }"""

  private fun assertInvalidCode(response: JsonNode) {
    Assertions.assertEquals(
        "Invalid verification code", response.at("/errors/0/message").asString(), "$response")
  }

  private fun assertNoErrors(response: JsonNode) {
    Assertions.assertTrue(response.path("errors").isMissingNode, "$response")
  }

  /** A solved challenge is accepted once only. */
  private fun postAsChallenge(query: String): JsonNode =
      post(
          jwtUtils.encodeJwt("challenge-${UUID.randomUUID()}", listOf(CHALLENGE_SOLVED_ROLE)),
          query)

  private fun post(token: String, query: String): JsonNode {
    val response =
        client.send(
            HttpRequest.newBuilder(URI("http://localhost:$port/api/graphql"))
                .header(HttpHeaders.AUTHORIZATION, "Bearer $token")
                .header(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .POST(
                    HttpRequest.BodyPublishers.ofString(
                        jsonMapper.writeValueAsString(mapOf("query" to query))))
                .build(),
            HttpResponse.BodyHandlers.ofString())
    Assertions.assertEquals(HttpStatus.OK.value(), response.statusCode(), response.body())
    return jsonMapper.readTree(response.body())
  }
}

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, RecordingMailServiceConfiguration::class)
class VerificationCodeHttpTests : VerificationCodeHttpTestSupport()

/** Resolvers then run asynchronously, outside of the thread which received the request. */
@SpringBootTest(
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = ["spring.threads.virtual.enabled=true"])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, RecordingMailServiceConfiguration::class)
class VirtualThreadVerificationCodeHttpTests : VerificationCodeHttpTestSupport()
