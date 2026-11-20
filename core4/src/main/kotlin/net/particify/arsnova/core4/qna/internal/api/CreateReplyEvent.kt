/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.qna.internal.api

import java.util.UUID
import net.particify.arsnova.core4.qna.Reply

/** Carries the Q&A, so that subscribers can tell whether a reply concerns them without a read. */
data class CreateReplyEvent(val postId: UUID, val qnaId: UUID, val reply: Reply)
