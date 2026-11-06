/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.user.internal

import java.security.SecureRandom
import java.text.MessageFormat
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.pow
import kotlin.math.roundToLong
import net.particify.arsnova.core4.common.exception.AccessDeniedException
import net.particify.arsnova.core4.common.exception.InvalidInputException
import net.particify.arsnova.core4.mail.MailAddressTemporarilyBlockedException
import net.particify.arsnova.core4.mail.MailService
import net.particify.arsnova.core4.user.LocalAccountPolicy
import net.particify.arsnova.core4.user.LocalUserService
import net.particify.arsnova.core4.user.MailAddressValidation
import net.particify.arsnova.core4.user.User
import net.particify.arsnova.core4.user.UserService
import net.particify.arsnova.core4.user.event.UserMailVerifiedEvent
import net.particify.arsnova.core4.user.event.UserPasswordChangedEvent
import net.particify.arsnova.core4.user.exception.AccountCreationNotAllowedException
import net.particify.arsnova.core4.user.exception.InvalidPasswordException
import net.particify.arsnova.core4.user.exception.InvalidUserStateException
import net.particify.arsnova.core4.user.exception.InvalidVerificationCodeException
import net.particify.arsnova.core4.user.exception.MailAddressAlreadyInUseException
import net.particify.arsnova.core4.user.exception.MailAddressNotAllowedException
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.orm.ObjectOptimisticLockingFailureException
import org.springframework.security.crypto.password.PasswordEncoder
import org.springframework.stereotype.Service

const val VERIFICATION_VALIDITY_HOURS = 48L
/** How long after its issue a code without attempts left is replaced on request. */
const val VERIFICATION_LOCKED_REISSUE_HOURS = 1L
const val VERIFICATION_MAX_ERRORS = 10
const val VERIFICATION_CODE_LENGTH = 6

@Suppress("TooManyFunctions")
@Service
class LocalUserServiceImpl(
    private val userService: UserService,
    private val userRepository: UserRepository,
    private val passwordEncoder: PasswordEncoder,
    private val mailService: MailService,
    private val eventPublisher: ApplicationEventPublisher,
    private val localAccountPolicy: LocalAccountPolicy,
    private val mailAddressValidation: MailAddressValidation,
    private val passwordPolicy: PasswordPolicy,
    mailProperties: UserMailProperties
) : LocalUserService {
  companion object {
    private val logger = LoggerFactory.getLogger(this::class.java)
  }

  private val secureRandom = SecureRandom()
  private val invitationUriPattern = mailProperties.invitationUriPattern
  private val verificationUriPattern = mailProperties.verificationUriPattern
  private val passwordResetUriPattern = mailProperties.passwordResetUriPattern

  fun claimUnverifiedUser(user: User, mailAddress: String, password: String, locale: Locale): User {
    mailAddressValidation.validate(mailAddress)
    checkAccountCreationAllowed(user)
    checkMailAddressAllowed(mailAddress)
    if (user.mailAddress != null) {
      throw InvalidUserStateException("Account not claimable", user.id!!)
    }
    checkNewPassword(user, password, mailAddress)
    val encodedPassword = encodePassword(password)
    prepareVerification(user, mailAddress)
    user.password = encodedPassword
    val persistedUser = userRepository.save(user)
    val template = determineMailVerificationTemplate(user)
    sendVerificationMail(persistedUser, template, locale)
    return persistedUser
  }

  fun initiateMailVerification(
      user: User,
      mailAddress: String,
      password: String,
      locale: Locale
  ): User {
    mailAddressValidation.validate(mailAddress)
    checkLocalAccountsEnabled()
    checkMailAddressAllowed(mailAddress)
    if (user.mailAddress == null || user.password == null) {
      throw InvalidUserStateException("No local login credentials", user.id!!)
    }
    if (!passwordEncoder.matches(password, user.password)) {
      throw InvalidInputException("Incorrect password")
    }
    prepareVerification(user, mailAddress)
    val persistedUser = userRepository.save(user)
    sendVerificationMail(persistedUser, "mail-verification", locale)
    return persistedUser
  }

  private fun sendVerificationMail(user: User, template: String, locale: Locale) {
    val code = toFixedLength(user.verificationCode!!)
    val verificationUri =
        MessageFormat.format(
            verificationUriPattern,
            user.id,
            code,
            user.verificationExpiresAt?.epochSecond.toString())
    val templateData = mapOf("code" to code, "verificationUri" to verificationUri)
    mailService.sendMail(user.unverifiedMailAddress!!, template, templateData, locale)
  }

  override fun inviteUser(
      inviter: User,
      mailAddress: String,
      template: String,
      data: Map<String, Any>,
      locale: Locale
  ): User {
    mailAddressValidation.validate(mailAddress)
    checkAccountCreationAllowed(inviter)
    checkLocalAccountsEnabled()
    checkInvitedMailAddressAllowed(inviter, mailAddress)
    val invitee = userService.createAccount()
    initiateVerification(invitee)
    invitee.unverifiedMailAddress = mailAddress
    val persistedInvitee = userRepository.save(invitee)
    val code = toFixedLength(invitee.verificationCode!!)
    val invitationUri =
        MessageFormat.format(
            invitationUriPattern,
            invitee.id,
            code,
            persistedInvitee.verificationExpiresAt?.epochSecond.toString())
    val templateData =
        data.plus(mapOf("code" to code, "inviter" to inviter, "invitationUri" to invitationUri))
    mailService.sendMail(persistedInvitee.unverifiedMailAddress!!, template, templateData, locale)
    return persistedInvitee
  }

  fun completeMailVerification(user: User, verificationCode: Int, password: String? = null): User {
    if (!user.isMailAddressVerificationActive()) {
      throw InvalidUserStateException("Mail verification not initiated", user.id!!)
    }
    val currentUser =
        checkVerificationCode(user, verificationCode) { it.unverifiedMailAddress != null }
    if (!password.isNullOrEmpty()) {
      if (!currentUser.password.isNullOrEmpty()) {
        throw InvalidInputException("Password is already set")
      }
      checkNewPassword(currentUser, password, currentUser.unverifiedMailAddress)
      currentUser.password = encodePassword(password)
    }
    return redeemingVerificationCode { updateMailAddressFromUnverified(currentUser) }
  }

  fun initiatePasswordReset(user: User, locale: Locale): User {
    checkLocalAccountsEnabled()
    if (user.password == null || user.mailAddress == null) {
      throw InvalidUserStateException("No local login credentials", user.id!!)
    }
    return initiatePasswordVerification(user, "password-reset", locale)
  }

  /**
   * Adds a local password to an account which has none, with the mailed code as the proof. The
   * completion is shared with the reset, which does not require a previous password either.
   */
  fun initiatePasswordSetup(user: User, locale: Locale): User {
    checkLocalAccountsEnabled()
    if (user.password != null) {
      throw InvalidUserStateException("Local password already set", user.id!!)
    }
    val mailAddress =
        user.mailAddress ?: throw InvalidUserStateException("No mail address", user.id!!)
    checkMailAddressAllowed(mailAddress)
    return initiatePasswordVerification(user, "password-setup", locale)
  }

  private fun initiatePasswordVerification(user: User, template: String, locale: Locale): User {
    val persistedUser = if (prepareVerification(user, null)) userRepository.save(user) else user
    sendPasswordMail(persistedUser, template, locale)
    return persistedUser
  }

  /**
   * Prepares the code to be mailed for verifying [unverifiedMailAddress], or for setting a password
   * if it is null, and returns whether [user] has changed.
   *
   * A valid code for the same purpose is kept, so that a new request does not reset the attempts
   * made with it. A valid code for another purpose is replaced, keeping its attempts and expiry, so
   * that switching purposes or addresses does not reset them either. A code for a password clears
   * any pending mail address.
   */
  private fun prepareVerification(user: User, unverifiedMailAddress: String?): Boolean {
    val pendingCodeUsable = hasUsableVerification(user)
    if (pendingCodeUsable && user.unverifiedMailAddress == unverifiedMailAddress?.lowercase()) {
      return false
    }
    if (pendingCodeUsable) {
      user.verificationCode = generateNumericCode()
    } else {
      initiateVerification(user)
    }
    user.unverifiedMailAddress = unverifiedMailAddress
    return true
  }

  /**
   * A code without attempts left is replaced once it is old enough. Until then a request for a code
   * is refused like a mail during the cooldown, so that the response does not reveal the attempts.
   */
  private fun hasUsableVerification(user: User): Boolean {
    val expiresAt = user.verificationExpiresAt ?: return false
    if (user.verificationCode == null || Instant.now() >= expiresAt) {
      return false
    }
    if (user.verificationErrors!! < VERIFICATION_MAX_ERRORS) {
      return true
    }
    val issuedAt = expiresAt.minus(VERIFICATION_VALIDITY_HOURS, ChronoUnit.HOURS)
    if (Instant.now() < issuedAt.plus(VERIFICATION_LOCKED_REISSUE_HOURS, ChronoUnit.HOURS)) {
      throw MailAddressTemporarilyBlockedException()
    }
    return false
  }

  private fun sendPasswordMail(user: User, template: String, locale: Locale) {
    val code = toFixedLength(user.verificationCode!!)
    val passwordResetUri = MessageFormat.format(passwordResetUriPattern, user.mailAddress!!)
    val templateData = mapOf("code" to code, "passwordResetUri" to passwordResetUri)
    mailService.sendMail(user.mailAddress!!, template, templateData, locale)
  }

  fun completePasswordReset(user: User, password: String, verificationCode: Int): User {
    checkLocalAccountsEnabled()
    if (!user.isPasswordResetVerificationActive()) {
      throw InvalidUserStateException("Password reset not initiated", user.id!!)
    }
    val currentUser =
        checkVerificationCode(user, verificationCode) { it.unverifiedMailAddress == null }
    checkNewPassword(currentUser, password, currentUser.mailAddress)
    currentUser.password = encodePassword(password)
    currentUser.passwordChangedAt = Instant.now()
    currentUser.resetVerification()
    val persistedUser = redeemingVerificationCode { userRepository.save(currentUser) }
    eventPublisher.publishEvent(UserPasswordChangedEvent(persistedUser.id!!))
    return persistedUser
  }

  private fun checkLocalAccountsEnabled() {
    if (!localAccountPolicy.enabled) {
      throw AccessDeniedException("Local accounts are disabled")
    }
  }

  private fun checkAccountCreationAllowed(actor: User) {
    if (!localAccountPolicy.mayCreateAccount(actor)) {
      throw AccountCreationNotAllowedException()
    }
  }

  private fun checkMailAddressAllowed(mailAddress: String) {
    if (!localAccountPolicy.isMailAddressAllowed(mailAddress)) {
      throw MailAddressNotAllowedException(localAccountPolicy.allowedMailAddressDomains)
    }
  }

  private fun checkInvitedMailAddressAllowed(inviter: User, mailAddress: String) {
    if (!localAccountPolicy.mayInviteMailAddress(inviter, mailAddress)) {
      throw MailAddressNotAllowedException(localAccountPolicy.allowedMailAddressDomains)
    }
  }

  private fun checkNewPassword(user: User, password: String, mailAddress: String?) {
    PasswordValidator.check(password)
    passwordPolicy.checkStrength(password, mailAddress, user.givenName, user.surname)
  }

  /** A password the encoder cannot store, such as an overly long one, is a client error. */
  private fun encodePassword(password: String): String? =
      try {
        passwordEncoder.encode(password)
      } catch (e: IllegalArgumentException) {
        throw InvalidPasswordException(e)
      }

  private fun initiateVerification(user: User) {
    user.resetVerification()
    user.verificationCode = generateNumericCode()
    user.verificationExpiresAt = Instant.now().plus(VERIFICATION_VALIDITY_HOURS, ChronoUnit.HOURS)
    val code = toFixedLength(user.verificationCode!!)
    logger.debug(
        "Generated verification code. User: {}, Code: {}, Expires at: {}",
        user.id,
        code,
        user.verificationExpiresAt)
  }

  /**
   * Counts the attempt before comparing the code, so that attempts made at the same time cannot
   * exceed the limit between them. Returns the user as stored after counting, which the caller has
   * to continue with: the passed one is outdated.
   */
  private fun checkVerificationCode(
      user: User,
      verificationCode: Int,
      isPurpose: (User) -> Boolean
  ): User {
    if (userRepository.countVerificationAttempt(
        user.id!!, VERIFICATION_MAX_ERRORS, Instant.now()) == 0) {
      throw InvalidVerificationCodeException()
    }
    val currentUser = userRepository.findByIdOrNull(user.id!!)
    if (currentUser == null ||
        !isPurpose(currentUser) ||
        currentUser.verificationCode != verificationCode) {
      throw InvalidVerificationCodeException()
    }
    return currentUser
  }

  /** A redemption of the same code which completed first has already used it up. */
  private fun <T> redeemingVerificationCode(redeem: () -> T): T =
      try {
        redeem()
      } catch (e: ObjectOptimisticLockingFailureException) {
        throw InvalidVerificationCodeException(e)
      }

  fun updatePassword(user: User, oldPassword: String, newPassword: String): User {
    checkLocalAccountsEnabled()
    if (user.password == null) {
      throw InvalidUserStateException("No local login credentials", user.id!!)
    }
    if (!passwordEncoder.matches(oldPassword, user.password)) {
      throw InvalidInputException("Incorrect old password")
    }
    checkNewPassword(user, newPassword, user.mailAddress)
    user.password = encodePassword(newPassword)
    user.passwordChangedAt = Instant.now()
    val persistedUser = userRepository.save(user)
    eventPublisher.publishEvent(UserPasswordChangedEvent(persistedUser.id!!))
    return persistedUser
  }

  private fun toFixedLength(code: Int): String {
    return String.format("%0" + VERIFICATION_CODE_LENGTH + "d", code)
  }

  private fun generateNumericCode(): Int {
    return secureRandom
        .nextLong(10.0.pow(VERIFICATION_CODE_LENGTH.toDouble()).roundToLong() - 1)
        .toInt()
  }

  fun restartVerification(user: User, locale: Locale): Boolean {
    val expiresAt = user.verificationExpiresAt
    if (user.unverifiedMailAddress == null || expiresAt == null) {
      throw InvalidUserStateException("Mail verification not initiated", user.id!!)
    }
    if (prepareVerification(user, user.unverifiedMailAddress)) {
      userRepository.save(user)
    }
    val template = determineMailVerificationTemplate(user)
    sendVerificationMail(user, template, locale)
    return true
  }

  private fun determineMailVerificationTemplate(user: User): String {
    return if (user.mailAddress != null) "mail-verification"
    else if (userRepository.existsByMailAddress(user.unverifiedMailAddress!!)) "welcome-back"
    else "welcome-verification"
  }

  override fun verifyUser(user: User): User {
    if (user.unverifiedMailAddress == null || user.username != null) {
      throw InvalidUserStateException("No verification in process or already verified", user.id!!)
    }
    return updateMailAddressFromUnverified(user)
  }

  private fun updateMailAddressFromUnverified(user: User): User {
    if (userRepository.existsByMailAddress(user.unverifiedMailAddress!!)) {
      throw MailAddressAlreadyInUseException()
    }
    user.mailAddress = user.unverifiedMailAddress
    user.username = user.unverifiedMailAddress
    user.resetVerification()
    val persistedUser = userRepository.save(user)
    eventPublisher.publishEvent(UserMailVerifiedEvent(persistedUser.id!!))
    return persistedUser
  }
}
