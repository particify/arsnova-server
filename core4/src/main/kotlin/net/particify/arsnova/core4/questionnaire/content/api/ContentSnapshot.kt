/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.content.api

import graphql.GraphQLContext
import graphql.execution.DataFetcherResult
import net.particify.arsnova.core4.questionnaire.content.Content

/**
 * The answer statistics of a content as one reader may see them, null where the reader may not see
 * a value yet. Handed to the content's field resolvers in the local context, so that a content
 * computed once and shared by all subscribers resolves its statistics without reading anything per
 * subscriber.
 */
data class ContentStatistics(
    val answerCount: Int?,
    val abstentionCount: Int?,
    val correctAnswerCount: Int?,
    val hasAnswers: Boolean
) {
  companion object {
    const val LOCAL_CONTEXT_KEY = "contentStatistics"
  }
}

/**
 * A content with its complete answer statistics, read in one transaction. The statistics are only
 * handed out cut to a reader, see [forReader].
 */
class ContentSnapshot(
    val content: Content,
    private val answerCount: Int,
    private val abstentionCount: Int,
    private val correctAnswerCount: Int,
    private val hasAnswers: Boolean
) {
  /**
   * Cuts the statistics to a reader who may see the counts or not, and the correct answers among
   * them or not, as decided for the content this snapshot carries.
   */
  fun forReader(statisticsVisible: Boolean, solutionVisible: Boolean): DataFetcherResult<Content> {
    val statistics =
        ContentStatistics(
            answerCount = answerCount.takeIf { statisticsVisible },
            abstentionCount = abstentionCount.takeIf { statisticsVisible },
            correctAnswerCount = correctAnswerCount.takeIf { solutionVisible },
            hasAnswers = hasAnswers)
    return DataFetcherResult.newResult<Content>()
        .data(content)
        .localContext(GraphQLContext.of(mapOf(ContentStatistics.LOCAL_CONTEXT_KEY to statistics)))
        .build()
  }
}
