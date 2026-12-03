/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.user.exception

class InvalidVerificationCodeException(cause: Throwable? = null) :
    RuntimeException("Invalid verification code", cause)
