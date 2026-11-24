/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.questionnaire.api

import java.util.UUID
import net.particify.arsnova.core4.questionnaire.questionnaire.Questionnaire
import org.springframework.security.access.PermissionEvaluator
import org.springframework.security.core.Authentication

/**
 * Whether the subscriber moderates the questionnaire, which owners and editors do as well. A
 * subscription decides this once when subscribing, since its emissions run without the security
 * context and are shared by every subscriber, so that no emission reads anything per subscriber.
 *
 * Both the subscriber's role and their membership of the room are therefore fixed at subscription:
 * a role lowered or revoked, or a room left, while subscribed only takes effect on the next
 * subscription. That is bounded by the lifetime of the token which authenticated the WebSocket
 * session (`security.jwt.validity-period`): the session is closed once it expires, and subscribing
 * again checks the permission anew. Only sessions authenticated by a user JWT
 * (`UserJwtAuthentication`) are closed that way.
 */
fun PermissionEvaluator.isSubscriberModerating(
    authentication: Authentication,
    questionnaireId: UUID
): Boolean = hasPermission(authentication, questionnaireId, "Questionnaire", "moderate")

/** As above, for a questionnaire loaded already. */
fun PermissionEvaluator.isSubscriberModerating(
    authentication: Authentication,
    questionnaire: Questionnaire
): Boolean = hasPermission(authentication, questionnaire, "moderate")
