/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.user

import java.time.Instant
import java.util.Locale
import net.particify.arsnova.core4.TestcontainersConfiguration
import net.particify.arsnova.core4.mail.MailAddressTemporarilyBlockedException
import net.particify.arsnova.core4.user.internal.LocalUserServiceImpl
import net.particify.arsnova.core4.user.internal.UserRepository
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.context.annotation.Import
import org.springframework.orm.ObjectOptimisticLockingFailureException
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.test.context.ActiveProfiles

private const val INVITATION_TEMPLATE = "admin-invitation-verification"
private const val STRONG_PASSWORD = "sXQodP0UYeGQXuXE"

/** Requests for a code which the mail cooldown refuses, so that no mail could carry the code. */
@SpringBootTest
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, RecordingMailServiceConfiguration::class)
class VerificationMailCooldownTests {
  @Autowired lateinit var localUserService: LocalUserServiceImpl
  @Autowired lateinit var mailService: RecordingMailService
  @Autowired lateinit var passwordEncoder: PasswordEncoder
  @Autowired lateinit var userRepository: UserRepository

  /** A request refused by the mail cooldown leaves the account as it was. */
  @Test
  fun shouldNotIssueResetCodeWhileMailIsBlocked() {
    val mailAddress = "shouldnotissueresetcodewhilemailisblocked@example.com"
    val user =
        userRepository.save(
            User(
                mailAddress = mailAddress,
                password = passwordEncoder.encode(STRONG_PASSWORD),
                verificationCode = 123456,
                verificationErrors = 3,
                verificationExpiresAt = Instant.now().minusSeconds(10)))
    assertUnchangedWhileBlocked(mailAddress, user) {
      localUserService.initiatePasswordReset(it, Locale.ENGLISH)
    }
  }

  @Test
  fun shouldNotClaimWhileMailIsBlocked() {
    val mailAddress = "shouldnotclaimwhilemailisblocked@example.com"
    val user = userRepository.save(User())
    assertUnchangedWhileBlocked(mailAddress, user) {
      localUserService.claimUnverifiedUser(it, mailAddress, STRONG_PASSWORD, Locale.ENGLISH)
    }
    Assertions.assertNull(userRepository.findByIdOrNull(user.id!!)!!.password)
  }

  @Test
  fun shouldNotChangeMailAddressWhileMailIsBlocked() {
    val mailAddress = "shouldnotchangemailaddresswhileblocked-new@example.com"
    val user =
        userRepository.save(localAccountUser("shouldnotchangemailaddresswhileblocked@example.com"))
    assertUnchangedWhileBlocked(mailAddress, user) {
      localUserService.initiateMailVerification(it, mailAddress, STRONG_PASSWORD, Locale.ENGLISH)
    }
  }

  @Test
  fun shouldNotRestartVerificationWhileMailIsBlocked() {
    val mailAddress = "shouldnotrestartverificationwhilemailisblocked@example.com"
    val user =
        userRepository.save(
            User(
                unverifiedMailAddress = mailAddress,
                verificationCode = 123456,
                verificationErrors = 3,
                verificationExpiresAt = Instant.now().minusSeconds(10)))
    assertUnchangedWhileBlocked(mailAddress, user) {
      localUserService.restartVerification(it, Locale.ENGLISH)
    }
  }

  /** An invitation refused by the cooldown creates no account, which the inviter could target. */
  @Test
  fun shouldNotCreateInvitationAccountWhileMailIsBlocked() {
    val mailAddress = "shouldnotcreateinvitationaccountwhileblocked@example.com"
    val inviter = User(username = "admin", roles = mutableSetOf(Role().apply { name = ADMIN_ROLE }))
    localUserService.inviteUser(inviter, mailAddress, INVITATION_TEMPLATE, mapOf(), Locale.ENGLISH)
    val mailCount = mailService.data.size
    mailService.blockedAddresses.add(mailAddress)
    try {
      assertThrows<MailAddressTemporarilyBlockedException> {
        localUserService.inviteUser(
            inviter, mailAddress, INVITATION_TEMPLATE, mapOf(), Locale.ENGLISH)
      }
    } finally {
      mailService.blockedAddresses.remove(mailAddress)
    }
    Assertions.assertEquals(mailCount, mailService.data.size)
    Assertions.assertEquals(
        1, userRepository.count(QUser.user.unverifiedMailAddress.eq(mailAddress)))
  }

  /** The mail is sent only once the code it carries has been stored. */
  @Test
  fun shouldNotSendResetMailIfCodeCannotBeStored() {
    val user =
        userRepository.save(
            localAccountUser("shouldnotsendresetmailifcodecannotbestored@example.com"))
    val staleUser = userRepository.findByIdOrNull(user.id!!)!!
    userRepository.save(userRepository.findByIdOrNull(user.id!!)!!.apply { language = "de" })
    val mailCount = mailService.data.size
    assertThrows<ObjectOptimisticLockingFailureException> {
      localUserService.initiatePasswordReset(staleUser, Locale.ENGLISH)
    }
    Assertions.assertEquals(mailCount, mailService.data.size)
  }

  /**
   * Runs [request] with a copy of [user] while mails to [mailAddress] are blocked, and asserts that
   * it is refused without a mail and without changing the stored user.
   */
  private fun assertUnchangedWhileBlocked(
      mailAddress: String,
      user: User,
      request: (User) -> Unit
  ) {
    val before = userRepository.findByIdOrNull(user.id!!)!!
    val mailCount = mailService.data.size
    mailService.blockedAddresses.add(mailAddress)
    try {
      assertThrows<MailAddressTemporarilyBlockedException> {
        request(userRepository.findByIdOrNull(user.id!!)!!)
      }
    } finally {
      mailService.blockedAddresses.remove(mailAddress)
    }
    Assertions.assertEquals(mailCount, mailService.data.size)
    val after = userRepository.findByIdOrNull(user.id!!)!!
    Assertions.assertEquals(before.version, after.version)
    Assertions.assertEquals(before.verificationCode, after.verificationCode)
    Assertions.assertEquals(before.verificationErrors, after.verificationErrors)
    Assertions.assertEquals(before.verificationExpiresAt, after.verificationExpiresAt)
    Assertions.assertEquals(before.unverifiedMailAddress, after.unverifiedMailAddress)
  }

  private fun localAccountUser(mailAddress: String) =
      User(mailAddress = mailAddress, password = passwordEncoder.encode(STRONG_PASSWORD))
}
