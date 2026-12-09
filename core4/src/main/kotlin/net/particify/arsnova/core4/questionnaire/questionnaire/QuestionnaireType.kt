/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.questionnaire

import net.particify.arsnova.core4.questionnaire.content.ContentFormatData
import net.particify.arsnova.core4.questionnaire.content.FlashcardContentFormatData
import net.particify.arsnova.core4.questionnaire.content.SlideContentFormatData

enum class QuestionnaireType {
  MIXED,
  QUIZ,
  SURVEY,
  FLASHCARDS;

  /**
   * Whether a content fits this type of questionnaire: a quiz takes only contents with a correct
   * answer and a survey only contents without one. Slides fit everywhere.
   */
  fun accepts(formatData: ContentFormatData): Boolean =
      formatData is SlideContentFormatData ||
          when (this) {
            MIXED -> true
            FLASHCARDS -> formatData is FlashcardContentFormatData
            QUIZ -> formatData.format in QUIZ_FORMATS && formatData.hasCorrectAnswer()
            SURVEY -> formatData.format in SURVEY_FORMATS && !formatData.hasCorrectAnswer()
          }

  /** Whether a new questionnaire of this type starts with its correct options published. */
  val defaultCorrectOptionsPublished: Boolean?
    get() = if (this == FLASHCARDS || this == SURVEY) null else true

  /** The leaderboard setting a new questionnaire of this type starts with. */
  val defaultLeaderboardEnabled: Boolean?
    get() = if (this == QUIZ) true else null

  /** The publishing mode a new questionnaire of this type starts with. */
  val defaultPublishingMode: QuestionnairePublishingMode
    get() = if (this == QUIZ) QuestionnairePublishingMode.LIVE else QuestionnairePublishingMode.ALL

  /** Whether a new questionnaire of this type starts with its statistics published. */
  val defaultStatisticsPublished: Boolean?
    get() = if (this == FLASHCARDS) null else true

  companion object {
    private val QUIZ_FORMATS = setOf("BINARY", "CHOICE", "NUMERIC", "SHORT_ANSWER", "SORT")
    private val SURVEY_FORMATS =
        setOf("BINARY", "CHOICE", "NUMERIC", "PRIORITIZATION", "SCALE", "TEXT", "WORDCLOUD")
  }
}
