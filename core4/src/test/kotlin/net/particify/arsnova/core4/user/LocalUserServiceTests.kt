/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.user

import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import net.particify.arsnova.core4.TestcontainersConfiguration
import net.particify.arsnova.core4.common.exception.InvalidInputException
import net.particify.arsnova.core4.mail.MailAddressTemporarilyBlockedException
import net.particify.arsnova.core4.user.exception.InvalidPasswordException
import net.particify.arsnova.core4.user.exception.InvalidUserStateException
import net.particify.arsnova.core4.user.exception.InvalidVerificationCodeException
import net.particify.arsnova.core4.user.exception.WeakPasswordException
import net.particify.arsnova.core4.user.internal.LocalUserServiceImpl
import net.particify.arsnova.core4.user.internal.UserRepository
import net.particify.arsnova.core4.user.internal.VERIFICATION_MAX_ERRORS
import net.particify.arsnova.core4.user.internal.VERIFICATION_VALIDITY_HOURS
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.context.ActiveProfiles

/** Random, so that nothing but its length and character set make it hard to guess. */
private const val STRONG_PASSWORD = "sXQodP0UYeGQXuXE"

private const val CONCURRENT_ATTEMPTS = 30

private val WEAK_PASSWORDS = listOf("abcXYZ123!", "AaBbCc123", "1qay2wsx", "P@ssw0rd", "Aaaaaaaa")

/** Strong passwords which cannot be set: two that a login form cannot reproduce, one too long. */
private val INVALID_PASSWORDS =
    listOf(
        "$STRONG_PASSWORD ",
        "\u00A0$STRONG_PASSWORD",
        "sXQodP0U\nYeGQXuXE",
        "ä".repeat(30) + STRONG_PASSWORD)

@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, RecordingMailServiceConfiguration::class)
class LocalUserServiceTests {
  @Autowired lateinit var localUserService: LocalUserServiceImpl
  @Autowired lateinit var mailService: RecordingMailService
  @Autowired lateinit var passwordEncoder: PasswordEncoder
  @Autowired lateinit var userRepository: UserRepository

  @Test
  fun shouldClaimUnverifiedUser() {
    val mailAddress = "shouldClaimUnverifiedUser@example.com"
    val user = User()
    Assertions.assertDoesNotThrow {
      localUserService.claimUnverifiedUser(user, mailAddress, STRONG_PASSWORD, Locale.ENGLISH)
    }
    Assertions.assertEquals(mailAddress.lowercase(), user.unverifiedMailAddress)
    Assertions.assertNull(user.mailAddress)
    Assertions.assertNotNull(user.password)
    Assertions.assertNotNull(user.verificationCode)
    Assertions.assertNotNull(user.verificationExpiresAt)
  }

  @Test
  fun shouldNotClaimVerifiedUser() {
    val mailAddress = "shouldNotClaimVerifiedUser@example.com"
    val user = User(mailAddress = "verified-user@example.com", password = "{noop}password")
    Assertions.assertThrows(RuntimeException::class.java) {
      localUserService.claimUnverifiedUser(user, mailAddress, "password", Locale.ENGLISH)
    }
  }

  @Test
  fun shouldInitiateMailVerification() {
    val mailAddress = "shouldInitiateMailVerification@example.com"
    val password = "password"
    val user =
        User(mailAddress = "oldMailAdress@example.com", password = passwordEncoder.encode(password))
    localUserService.initiateMailVerification(user, mailAddress, password, Locale.ENGLISH)
    Assertions.assertEquals(mailAddress.lowercase(), user.unverifiedMailAddress)
    Assertions.assertNotNull(user.verificationCode)
    Assertions.assertNotNull(user.verificationExpiresAt)
  }

  @Test
  fun shouldVerifyMail() {
    val mailAddress = "shouldVerifyMail@example.com"
    val user =
        userRepository.save(
            User(
                unverifiedMailAddress = mailAddress,
                verificationCode = 12345678,
                verificationExpiresAt = Instant.now().plusSeconds(10)))
    Assertions.assertDoesNotThrow {
      localUserService.completeMailVerification(user, user.verificationCode!!)
    }
  }

  @Test
  fun shouldNotVerifyMailOnCodeMismatch() {
    val mailAddress = "shouldVerifyMail@example.com"
    val user =
        userRepository.save(
            User(
                unverifiedMailAddress = mailAddress,
                verificationCode = 12345678,
                verificationExpiresAt = Instant.now().plusSeconds(10)))
    Assertions.assertThrows(InvalidVerificationCodeException::class.java) {
      localUserService.completeMailVerification(user, 87654321)
    }
  }

  @Test
  fun shouldNotVerifyMailAfterExpiration() {
    val mailAddress = "shouldVerifyMail@example.com"
    val user =
        User(
            id = UUID.nameUUIDFromBytes("Test User".toByteArray()),
            unverifiedMailAddress = mailAddress,
            verificationCode = 12345678,
            verificationExpiresAt = Instant.now().minusSeconds(10))
    Assertions.assertThrows(InvalidUserStateException::class.java) {
      localUserService.completeMailVerification(user, user.verificationCode!!)
    }
  }

  /** A mail address parked by the v3 migration has no verification to restart. */
  @Test
  fun shouldNotRestartVerificationWithoutExpiry() {
    val user =
        User(
            id = UUID.nameUUIDFromBytes("Parked User".toByteArray()),
            unverifiedMailAddress = "parked@example.com")
    Assertions.assertThrows(InvalidUserStateException::class.java) {
      localUserService.restartVerification(user, Locale.ENGLISH)
    }
  }

  @Test
  fun shouldNotInitiateMailVerificationWithoutPassword() {
    val user =
        User(
            id = UUID.nameUUIDFromBytes("Directory User".toByteArray()),
            mailAddress = "shouldNotInitiateMailVerificationWithoutPassword@example.com")
    Assertions.assertThrows(InvalidUserStateException::class.java) {
      localUserService.initiateMailVerification(
          user, "new-address@example.com", "password", Locale.ENGLISH)
    }
  }

  @Test
  fun shouldInitiatePasswordSetup() {
    val user = User(mailAddress = "shouldInitiatePasswordSetup@example.com")
    localUserService.initiatePasswordSetup(user, Locale.ENGLISH)
    Assertions.assertNotNull(user.verificationCode)
    Assertions.assertNotNull(user.verificationExpiresAt)
    Assertions.assertTrue(user.isPasswordResetVerificationActive())
  }

  @Test
  fun shouldSendPasswordSetupMail() {
    val mailAddress = "shouldsendpasswordsetupmail@example.com"
    localUserService.initiatePasswordSetup(User(mailAddress = mailAddress), Locale.ENGLISH)
    Assertions.assertTrue(mailService.recipients.contains(mailAddress))
    Assertions.assertTrue(mailService.templates.contains("password-setup"))
  }

  @Test
  fun shouldNotInitiatePasswordSetupWithPassword() {
    val user =
        User(
            id = UUID.nameUUIDFromBytes("Local Account User".toByteArray()),
            mailAddress = "shouldNotInitiatePasswordSetupWithPassword@example.com",
            password = "{noop}password")
    Assertions.assertThrows(InvalidUserStateException::class.java) {
      localUserService.initiatePasswordSetup(user, Locale.ENGLISH)
    }
  }

  /** Without an address there is nothing to send the code to. */
  @Test
  fun shouldNotInitiatePasswordSetupWithoutMailAddress() {
    val user =
        User(id = UUID.nameUUIDFromBytes("Mailless User".toByteArray()), username = "mailless-user")
    Assertions.assertThrows(InvalidUserStateException::class.java) {
      localUserService.initiatePasswordSetup(user, Locale.ENGLISH)
    }
  }

  /** The setup shares its completion with the reset, which needs no previous password either. */
  @Test
  fun shouldCompletePasswordSetup() {
    val user =
        localUserService.initiatePasswordSetup(
            User(mailAddress = "shouldcompletepasswordsetup@example.com"), Locale.ENGLISH)
    val updatedUser =
        localUserService.completePasswordReset(user, STRONG_PASSWORD, user.verificationCode!!)
    Assertions.assertNotNull(updatedUser.password)
    Assertions.assertNotNull(updatedUser.passwordChangedAt)
  }

  @Test
  fun shouldNotClaimUnverifiedUserWithWeakPassword() {
    WEAK_PASSWORDS.forEach {
      val user = User()
      assertThrows<WeakPasswordException>(it) {
        localUserService.claimUnverifiedUser(
            user, "shouldNotClaimWithWeakPassword@example.com", it, Locale.ENGLISH)
      }
      Assertions.assertNull(user.password)
    }
  }

  @Test
  fun shouldNotClaimUnverifiedUserWithInvalidPassword() {
    INVALID_PASSWORDS.forEach {
      val user = User()
      assertThrows<InvalidPasswordException>(it) {
        localUserService.claimUnverifiedUser(
            user, "shouldNotClaimWithInvalidPassword@example.com", it, Locale.ENGLISH)
      }
      Assertions.assertNull(user.password)
      Assertions.assertNull(user.unverifiedMailAddress)
    }
  }

  @Test
  fun shouldClaimUnverifiedUserWithPassphrase() {
    val user = User()
    val passphrase = "quorvex blandimor tessaly"
    localUserService.claimUnverifiedUser(
        user, "shouldClaimWithPassphrase@example.com", passphrase, Locale.ENGLISH)
    Assertions.assertTrue(passwordEncoder.matches(passphrase, user.password))
  }

  @Test
  fun shouldNotVerifyMailWithInvalidPassword() {
    INVALID_PASSWORDS.forEach {
      val user =
          userRepository.save(
              User(
                  unverifiedMailAddress = "shouldNotVerifyMailWithInvalidPassword@example.com",
                  verificationCode = 12345678,
                  verificationExpiresAt = Instant.now().plusSeconds(10)))
      assertThrows<InvalidPasswordException>(it) {
        localUserService.completeMailVerification(user, user.verificationCode!!, it)
      }
      Assertions.assertNull(userRepository.findByIdOrNull(user.id!!)!!.password)
    }
  }

  @Test
  fun shouldNotVerifyMailWithWeakPassword() {
    WEAK_PASSWORDS.forEach {
      val user =
          userRepository.save(
              User(
                  unverifiedMailAddress = "shouldNotVerifyMailWithWeakPassword@example.com",
                  verificationCode = 12345678,
                  verificationExpiresAt = Instant.now().plusSeconds(10)))
      assertThrows<WeakPasswordException>(it) {
        localUserService.completeMailVerification(user, user.verificationCode!!, it)
      }
      Assertions.assertNull(userRepository.findByIdOrNull(user.id!!)!!.password)
    }
  }

  @Test
  fun shouldVerifyMailWithStrongPassword() {
    val user =
        userRepository.save(
            User(
                unverifiedMailAddress = "shouldVerifyMailWithStrongPassword@example.com",
                verificationCode = 12345678,
                verificationExpiresAt = Instant.now().plusSeconds(10)))
    val verifiedUser =
        localUserService.completeMailVerification(user, user.verificationCode!!, STRONG_PASSWORD)
    Assertions.assertTrue(passwordEncoder.matches(STRONG_PASSWORD, verifiedUser.password))
  }

  @Test
  fun shouldNotResetToWeakPassword() {
    val user =
        localUserService.initiatePasswordSetup(
            User(mailAddress = "shouldnotresettoweakpassword@example.com"), Locale.ENGLISH)
    WEAK_PASSWORDS.forEach {
      assertThrows<WeakPasswordException>(it) {
        localUserService.completePasswordReset(user, it, user.verificationCode!!)
      }
      Assertions.assertNull(userRepository.findByIdOrNull(user.id!!)!!.password)
    }
  }

  @Test
  fun shouldNotResetToInvalidPassword() {
    val user =
        localUserService.initiatePasswordSetup(
            User(mailAddress = "shouldnotresettoinvalidpassword@example.com"), Locale.ENGLISH)
    INVALID_PASSWORDS.forEach {
      assertThrows<InvalidPasswordException>(it) {
        localUserService.completePasswordReset(user, it, user.verificationCode!!)
      }
      Assertions.assertNull(userRepository.findByIdOrNull(user.id!!)!!.password)
    }
  }

  /**
   * Requesting the reset again resends the pending code, so that attempts are not reset with it.
   */
  @Test
  fun shouldResendValidPasswordResetCode() {
    val user =
        localUserService.initiatePasswordReset(
            localAccountUser("shouldresendvalidpasswordresetcode@example.com"), Locale.ENGLISH)
    assertThrows<InvalidVerificationCodeException> {
      localUserService.completePasswordReset(
          user, STRONG_PASSWORD, (user.verificationCode!! + 1) % 1_000_000)
    }
    val pendingUser = userRepository.findByIdOrNull(user.id!!)!!
    val code = pendingUser.verificationCode
    val expiresAt = pendingUser.verificationExpiresAt
    localUserService.initiatePasswordReset(pendingUser, Locale.ENGLISH)
    val persistedUser = userRepository.findByIdOrNull(user.id!!)!!
    Assertions.assertEquals(code, persistedUser.verificationCode)
    Assertions.assertEquals(1, persistedUser.verificationErrors)
    Assertions.assertEquals(expiresAt, persistedUser.verificationExpiresAt)
    Assertions.assertEquals("%06d".format(code), mailService.data.last()["code"])
  }

  /** A locked code is answered like the mail cooldown, so that the response reveals no attempts. */
  @Test
  fun shouldNotReplaceRecentlyLockedPasswordResetCode() {
    val user = lockedPasswordResetUser("shouldnotreplacerecentlylockedcode@example.com", 10)
    assertNoMailWhileLocked(user) { localUserService.initiatePasswordReset(user, Locale.ENGLISH) }
  }

  @Test
  fun shouldReplaceLockedPasswordResetCodeLater() {
    val user = lockedPasswordResetUser("shouldreplacelockedcodelater@example.com", 120)
    val previousExpiresAt = user.verificationExpiresAt!!
    localUserService.initiatePasswordReset(user, Locale.ENGLISH)
    val persistedUser = userRepository.findByIdOrNull(user.id!!)!!
    Assertions.assertEquals(0, persistedUser.verificationErrors)
    Assertions.assertTrue(persistedUser.verificationExpiresAt!! > previousExpiresAt)
    Assertions.assertEquals(
        "%06d".format(persistedUser.verificationCode), mailService.data.last()["code"])
  }

  @Test
  fun shouldReplaceExpiredPasswordResetCode() {
    val user =
        userRepository.save(
            User(
                mailAddress = "shouldreplaceexpiredpasswordresetcode@example.com",
                password = passwordEncoder.encode(STRONG_PASSWORD),
                verificationCode = 123456,
                verificationErrors = 3,
                verificationExpiresAt = Instant.now().minusSeconds(10)))
    localUserService.initiatePasswordReset(user, Locale.ENGLISH)
    val persistedUser = userRepository.findByIdOrNull(user.id!!)!!
    Assertions.assertEquals(0, persistedUser.verificationErrors)
    Assertions.assertTrue(persistedUser.verificationExpiresAt!! > Instant.now())
    Assertions.assertEquals(
        "%06d".format(persistedUser.verificationCode), mailService.data.last()["code"])
  }

  @Test
  fun shouldKeepCodeWhenClaimingSameAddressAgain() {
    val mailAddress = "shouldkeepcodewhenclaimingsameaddressagain@example.com"
    val user = claimWithWrongAttempt(mailAddress)
    val code = user.verificationCode
    val expiresAt = user.verificationExpiresAt
    localUserService.claimUnverifiedUser(user, mailAddress, STRONG_PASSWORD, Locale.ENGLISH)
    val persistedUser = userRepository.findByIdOrNull(user.id!!)!!
    Assertions.assertEquals(code, persistedUser.verificationCode)
    Assertions.assertEquals(1, persistedUser.verificationErrors)
    Assertions.assertEquals(expiresAt, persistedUser.verificationExpiresAt)
    Assertions.assertEquals("%06d".format(code), mailService.data.last()["code"])
  }

  @Test
  fun shouldKeepCodeWhenClaimingSameAddressInOtherCase() {
    val user = claimWithWrongAttempt("Should-Keep-Code-In-Other-Case@Example.com")
    val code = user.verificationCode
    localUserService.claimUnverifiedUser(
        user, "should-keep-code-in-other-case@EXAMPLE.com", STRONG_PASSWORD, Locale.ENGLISH)
    val persistedUser = userRepository.findByIdOrNull(user.id!!)!!
    Assertions.assertEquals(code, persistedUser.verificationCode)
    Assertions.assertEquals(1, persistedUser.verificationErrors)
  }

  /** Another address gets its own code, but switching addresses does not restore attempts. */
  @Test
  fun shouldKeepAttemptsWhenClaimingAnotherAddress() {
    val user = claimWithWrongAttempt("shouldkeepattemptswhenclaimingfirst@example.com")
    val expiresAt = user.verificationExpiresAt
    val otherAddress = "shouldkeepattemptswhenclaimingsecond@example.com"
    localUserService.claimUnverifiedUser(user, otherAddress, STRONG_PASSWORD, Locale.ENGLISH)
    val persistedUser = userRepository.findByIdOrNull(user.id!!)!!
    Assertions.assertEquals(otherAddress, persistedUser.unverifiedMailAddress)
    Assertions.assertEquals(1, persistedUser.verificationErrors)
    Assertions.assertEquals(expiresAt, persistedUser.verificationExpiresAt)
    Assertions.assertEquals(
        "%06d".format(persistedUser.verificationCode), mailService.data.last()["code"])
  }

  @Test
  fun shouldKeepCodeWhenChangingToSameAddressAgain() {
    val mailAddress = "shouldkeepcodewhenchangingtosameaddressagain@example.com"
    val user =
        localUserService.initiateMailVerification(
            userRepository.save(localAccountUser("shouldkeepcodewhenchangingfrom@example.com")),
            mailAddress,
            STRONG_PASSWORD,
            Locale.ENGLISH)
    val pendingUser = withWrongAttempt(user)
    val code = pendingUser.verificationCode
    val expiresAt = pendingUser.verificationExpiresAt
    localUserService.initiateMailVerification(
        pendingUser, mailAddress, STRONG_PASSWORD, Locale.ENGLISH)
    val persistedUser = userRepository.findByIdOrNull(user.id!!)!!
    Assertions.assertEquals(code, persistedUser.verificationCode)
    Assertions.assertEquals(1, persistedUser.verificationErrors)
    Assertions.assertEquals(expiresAt, persistedUser.verificationExpiresAt)
  }

  @Test
  fun shouldNotReplaceRecentlyLockedCodeOnClaim() {
    val mailAddress = "shouldnotreplacerecentlylockedcodeonclaim@example.com"
    val user = lockedMailVerificationUser(mailAddress, 10)
    assertNoMailWhileLocked(user) {
      localUserService.claimUnverifiedUser(user, mailAddress, STRONG_PASSWORD, Locale.ENGLISH)
    }
  }

  @Test
  fun shouldNotRestartRecentlyLockedMailVerification() {
    val user = lockedMailVerificationUser("shouldnotrestartrecentlylocked@example.com", 10)
    assertNoMailWhileLocked(user) { localUserService.restartVerification(user, Locale.ENGLISH) }
  }

  @Test
  fun shouldRestartLockedMailVerificationLater() {
    val mailAddress = "shouldrestartlockedlater@example.com"
    val user = lockedMailVerificationUser(mailAddress, 120)
    val previousExpiresAt = user.verificationExpiresAt!!
    localUserService.restartVerification(user, Locale.ENGLISH)
    val persistedUser = userRepository.findByIdOrNull(user.id!!)!!
    Assertions.assertEquals(0, persistedUser.verificationErrors)
    Assertions.assertEquals(mailAddress, persistedUser.unverifiedMailAddress)
    Assertions.assertTrue(persistedUser.verificationExpiresAt!! > previousExpiresAt)
    Assertions.assertEquals(
        "%06d".format(persistedUser.verificationCode), mailService.data.last()["code"])
  }

  /** Attempts made at the same time are each counted, so together they cannot exceed the limit. */
  @Test
  fun shouldCountConcurrentVerificationAttempts() {
    val user =
        localUserService.initiatePasswordSetup(
            User(mailAddress = "shouldcountconcurrentverificationattempts@example.com"),
            Locale.ENGLISH)
    val code = user.verificationCode!!
    runConcurrently(user.id!!, CONCURRENT_ATTEMPTS) { copy, index ->
      localUserService.completePasswordReset(copy, STRONG_PASSWORD, (code + 1 + index) % 1_000_000)
    }
    val persistedUser = userRepository.findByIdOrNull(user.id!!)!!
    Assertions.assertEquals(VERIFICATION_MAX_ERRORS, persistedUser.verificationErrors)
    assertThrows<InvalidUserStateException> {
      localUserService.completePasswordReset(persistedUser, STRONG_PASSWORD, code)
    }
    Assertions.assertNull(userRepository.findByIdOrNull(user.id!!)!!.password)
  }

  @Test
  fun shouldRedeemVerificationCodeOnlyOnce() {
    val user =
        localUserService.initiatePasswordSetup(
            User(mailAddress = "shouldredeemverificationcodeonlyonce@example.com"), Locale.ENGLISH)
    val results =
        runConcurrently(user.id!!, 2) { copy, _ ->
          localUserService.completePasswordReset(copy, STRONG_PASSWORD, user.verificationCode!!)
        }
    Assertions.assertEquals(1, results.count { it.isSuccess })
    Assertions.assertInstanceOf(
        InvalidVerificationCodeException::class.java,
        results.single { it.isFailure }.exceptionOrNull())
  }

  @Test
  fun shouldNotUpdateToInvalidPassword() {
    val user = localAccountUser("shouldNotUpdateToInvalidPassword@example.com")
    INVALID_PASSWORDS.forEach {
      assertThrows<InvalidPasswordException>(it) {
        localUserService.updatePassword(user, STRONG_PASSWORD, it)
      }
      Assertions.assertTrue(passwordEncoder.matches(STRONG_PASSWORD, user.password))
    }
  }

  /** Passwords set before the rule existed keep working, so the old one is checked unchanged. */
  @Test
  fun shouldUpdateFromPasswordWithOuterWhitespace() {
    val oldPassword = " $STRONG_PASSWORD\t"
    val user =
        User(
            mailAddress = "shouldUpdateFromPasswordWithOuterWhitespace@example.com",
            password = passwordEncoder.encode(oldPassword))
    localUserService.updatePassword(user, oldPassword, STRONG_PASSWORD)
    Assertions.assertTrue(passwordEncoder.matches(STRONG_PASSWORD, user.password))
  }

  @Test
  fun shouldNotUpdateToWeakPassword() {
    val user = localAccountUser("shouldNotUpdateToWeakPassword@example.com")
    WEAK_PASSWORDS.forEach {
      assertThrows<WeakPasswordException>(it) {
        localUserService.updatePassword(user, STRONG_PASSWORD, it)
      }
      Assertions.assertTrue(passwordEncoder.matches(STRONG_PASSWORD, user.password))
    }
  }

  @Test
  fun shouldUpdateToStrongPassword() {
    val user = localAccountUser("shouldUpdateToStrongPassword@example.com")
    val newPassword = STRONG_PASSWORD.reversed()
    localUserService.updatePassword(user, STRONG_PASSWORD, newPassword)
    Assertions.assertTrue(passwordEncoder.matches(newPassword, user.password))
  }

  /** A wrong old password is reported as such, whatever the new one is. */
  @Test
  fun shouldCheckOldPasswordBeforeNewOne() {
    val user = localAccountUser("shouldCheckOldPasswordBeforeNewOne@example.com")
    assertThrows<InvalidInputException> {
      localUserService.updatePassword(user, "wrong-old-password", WEAK_PASSWORDS.first())
    }
  }

  /**
   * Runs [action] in parallel, each time with its own copy of the user loaded beforehand, as
   * separate requests would.
   */
  private fun runConcurrently(
      userId: UUID,
      count: Int,
      action: (User, Int) -> Unit
  ): List<Result<Unit>> {
    val start = CountDownLatch(1)
    val executor = Executors.newFixedThreadPool(count)
    try {
      val futures =
          (0 until count).map { index ->
            val copy = userRepository.findByIdOrNull(userId)!!
            executor.submit<Result<Unit>> {
              start.await()
              runCatching { action(copy, index) }
            }
          }
      start.countDown()
      return futures.map { it.get(1, TimeUnit.MINUTES) }
    } finally {
      executor.shutdownNow()
    }
  }

  /** A user whose reset code was issued [minutesAgo] and has no attempts left. */
  private fun lockedPasswordResetUser(mailAddress: String, minutesAgo: Long): User {
    val issuedAt = Instant.now().minus(minutesAgo, ChronoUnit.MINUTES)
    val user =
        userRepository.save(
            User(
                mailAddress = mailAddress,
                password = passwordEncoder.encode(STRONG_PASSWORD),
                verificationCode = 123456,
                verificationErrors = VERIFICATION_MAX_ERRORS,
                verificationExpiresAt =
                    issuedAt.plus(VERIFICATION_VALIDITY_HOURS, ChronoUnit.HOURS)))
    return userRepository.findByIdOrNull(user.id!!)!!
  }

  /** Claims [mailAddress] for a new account and makes one wrong attempt at the code. */
  private fun claimWithWrongAttempt(mailAddress: String): User =
      withWrongAttempt(
          localUserService.claimUnverifiedUser(
              userRepository.save(User()), mailAddress, STRONG_PASSWORD, Locale.ENGLISH))

  private fun withWrongAttempt(user: User): User {
    assertThrows<InvalidVerificationCodeException> {
      localUserService.completeMailVerification(user, (user.verificationCode!! + 1) % 1_000_000)
    }
    return userRepository.findByIdOrNull(user.id!!)!!
  }

  /** A user whose mail verification code was issued [minutesAgo] and has no attempts left. */
  private fun lockedMailVerificationUser(unverifiedMailAddress: String, minutesAgo: Long): User {
    val issuedAt = Instant.now().minus(minutesAgo, ChronoUnit.MINUTES)
    val user =
        userRepository.save(
            User(
                unverifiedMailAddress = unverifiedMailAddress,
                verificationCode = 123456,
                verificationErrors = VERIFICATION_MAX_ERRORS,
                verificationExpiresAt =
                    issuedAt.plus(VERIFICATION_VALIDITY_HOURS, ChronoUnit.HOURS)))
    return userRepository.findByIdOrNull(user.id!!)!!
  }

  private fun assertNoMailWhileLocked(user: User, request: () -> Unit) {
    val mailCount = mailService.data.size
    val code = user.verificationCode
    val expiresAt = user.verificationExpiresAt
    assertThrows<MailAddressTemporarilyBlockedException> { request() }
    Assertions.assertEquals(mailCount, mailService.data.size)
    val persistedUser = userRepository.findByIdOrNull(user.id!!)!!
    Assertions.assertEquals(code, persistedUser.verificationCode)
    Assertions.assertEquals(VERIFICATION_MAX_ERRORS, persistedUser.verificationErrors)
    Assertions.assertEquals(expiresAt, persistedUser.verificationExpiresAt)
  }

  private fun localAccountUser(mailAddress: String) =
      User(mailAddress = mailAddress, password = passwordEncoder.encode(STRONG_PASSWORD))
}
