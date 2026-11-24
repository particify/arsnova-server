/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.round.api

import java.time.Duration
import org.springframework.boot.context.properties.ConfigurationProperties

private const val DEFAULT_SAMPLE_INTERVAL_SECONDS = 3L

/**
 * @property sampleInterval how often at most a shared computation of the content updates or the
 *   leaderboard is recomputed while its changes keep coming
 */
@ConfigurationProperties(prefix = "questionnaire.subscriptions")
data class QuestionnaireSubscriptionProperties(
    val sampleInterval: Duration = Duration.ofSeconds(DEFAULT_SAMPLE_INTERVAL_SECONDS)
)
