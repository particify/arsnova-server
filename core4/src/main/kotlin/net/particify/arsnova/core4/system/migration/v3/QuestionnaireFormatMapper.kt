/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import java.util.UUID
import kotlin.math.floor
import kotlin.random.Random
import net.particify.arsnova.core4.common.AuditMetadata
import net.particify.arsnova.core4.questionnaire.answer.AnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.AnswerResultState
import net.particify.arsnova.core4.questionnaire.answer.BinaryAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.ChoiceAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.NumericAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.PrioritizationAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.ScaleAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.ShortAnswerAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.SortAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.TextAnswerFormatData
import net.particify.arsnova.core4.questionnaire.answer.WordcloudAnswerFormatData
import net.particify.arsnova.core4.questionnaire.content.BinaryContentFormatData
import net.particify.arsnova.core4.questionnaire.content.ChoiceContentFormatData
import net.particify.arsnova.core4.questionnaire.content.Content as QuestionnaireContent
import net.particify.arsnova.core4.questionnaire.content.ContentFormatData
import net.particify.arsnova.core4.questionnaire.content.FlashcardContentFormatData
import net.particify.arsnova.core4.questionnaire.content.KeywordBanning
import net.particify.arsnova.core4.questionnaire.content.NumericContentFormatData
import net.particify.arsnova.core4.questionnaire.content.PrioritizationContentFormatData
import net.particify.arsnova.core4.questionnaire.content.ScaleContentFormatData
import net.particify.arsnova.core4.questionnaire.content.ShortAnswerContentFormatData
import net.particify.arsnova.core4.questionnaire.content.SlideContentFormatData
import net.particify.arsnova.core4.questionnaire.content.SortContentFormatData
import net.particify.arsnova.core4.questionnaire.content.TextContentFormatData
import net.particify.arsnova.core4.questionnaire.content.WordcloudContentFormatData
import net.particify.arsnova.core4.questionnaire.exception.ContentFormatDataInvalidException
import net.particify.arsnova.core4.questionnaire.questionnaire.Questionnaire
import net.particify.arsnova.core4.questionnaire.questionnaire.QuestionnaireType
import net.particify.arsnova.core4.system.migration.v3.Answer as AnswerV3
import net.particify.arsnova.core4.system.migration.v3.Content as ContentV3
import org.slf4j.LoggerFactory

private const val BINARY_YES_INDEX = 0
private const val SUBJECT_LEGACY_PLACEHOLDER = "Subject"
private val RESULTS_KEPT =
    setOf(AnswerResultState.CORRECT, AnswerResultState.NEUTRAL, AnswerResultState.WRONG)

/**
 * [optionIndexes] holds the v4 index of each v3 option where v4 stores the options in another
 * order, as it does for sort contents.
 */
data class MappedContent(
    val body: String,
    val formatData: ContentFormatData,
    val duration: Int?,
    val weight: Int,
    val abstentionsAllowed: Boolean,
    val points: Int,
    val optionIndexes: List<Int>? = null,
) {
  /** Indexes outside the options stay as they are. */
  fun toV4OptionIndexes(indexes: List<Int>): List<Int> =
      indexes.map { optionIndexes?.getOrNull(it) ?: it }

  fun toContent(id: UUID, questionnaire: Questionnaire, auditMetadata: AuditMetadata) =
      QuestionnaireContent(
          id = id,
          questionnaire = questionnaire,
          body = body,
          formatData = formatData,
          duration = duration,
          weight = weight,
          abstentionsAllowed = abstentionsAllowed,
          points = points,
          auditMetadata = auditMetadata)
}

/** Abstentions have no [formatData]. */
data class MappedAnswer(
    val formatData: AnswerFormatData?,
    val result: AnswerResultState,
    val points: Int?,
    val durationMs: Int?,
    val hidden: Boolean,
)

/** Apart from counting dropped texts it holds no state, so contents can be mapped in any order. */
class QuestionnaireFormatMapper {
  private val logger = LoggerFactory.getLogger(this::class.java)

  var droppedSubjects = 0
    private set

  var droppedAdditionalTexts = 0
    private set

  private val contentMappers: Map<String, (ContentV3) -> ContentFormatData?> =
      mapOf(
          "BINARY" to { BinaryContentFormatData(isYes(it.correctOptionIndexes)) },
          "CHOICE" to { ChoiceContentFormatData(labels(it), it.correctOptionIndexes, it.multiple) },
          "FLASHCARD" to ::flashcard,
          "GRID" to { skipContent(it, "v4 has no grid format") },
          "NUMERIC" to
              {
                NumericContentFormatData(it.minNumber, it.maxNumber, it.correctNumber, it.tolerance)
              },
          "PRIORITIZATION" to { PrioritizationContentFormatData(labels(it)) },
          "SCALE" to ::scale,
          "SHORT_ANSWER" to
              {
                withBannedKeywords(ShortAnswerContentFormatData(it.correctTerms), it)
              },
          "SLIDE" to { SlideContentFormatData() },
          "SORT" to ::sort,
          "TEXT" to { TextContentFormatData(it.state?.answersPublished == true) },
          "WORDCLOUD" to { withBannedKeywords(WordcloudContentFormatData(it.maxAnswers), it) },
      )

  private val answerMappers: Map<String, (AnswerV3, MappedContent) -> AnswerFormatData?> =
      mapOf(
          "BINARY" to
              { a, _ ->
                a.selectedChoiceIndexes.firstOrNull()?.let {
                  BinaryAnswerFormatData(it == BINARY_YES_INDEX)
                }
              },
          "CHOICE" to
              { a, _ ->
                a.selectedChoiceIndexes.ifEmpty { null }?.let(::ChoiceAnswerFormatData)
              },
          "NUMERIC" to { a, _ -> a.selectedNumber?.let(::NumericAnswerFormatData) },
          "PRIORITIZATION" to { a, _ -> prioritization(a) },
          "SCALE" to
              { a, _ ->
                a.selectedChoiceIndexes.firstOrNull()?.let(::ScaleAnswerFormatData)
              },
          "SHORT_ANSWER" to { a, _ -> a.text?.let(::ShortAnswerAnswerFormatData) },
          "SORT" to
              { a, m ->
                a.selectedChoiceIndexes
                    .ifEmpty { null }
                    ?.let { SortAnswerFormatData(m.toV4OptionIndexes(it)) }
              },
          "TEXT" to { a, _ -> a.body?.let(::TextAnswerFormatData) },
          "WORDCLOUD" to { a, _ -> a.texts.ifEmpty { null }?.let(::WordcloudAnswerFormatData) },
      )

  /** Null for a content which is skipped; the reason has been logged then. */
  fun mapContent(content: ContentV3): MappedContent? {
    val mapper =
        contentMappers[content.format]
            ?: return skipContent(content, "unknown format ${content.format}")
    val (formatData, optionIndexes) = shuffleSortOptions(content, mapper(content) ?: return null)
    logDroppedTexts(content)
    validate(content, formatData)
    val weight = content.weight.coerceIn(QuestionnaireContent.WEIGHT_RANGE)
    return MappedContent(
        body = truncateBody(content),
        formatData = formatData,
        optionIndexes = optionIndexes,
        duration =
            content.duration
                .takeIf { it > 0 }
                ?.coerceAtMost(QuestionnaireContent.DURATION_RANGE.last),
        weight = weight,
        abstentionsAllowed = content.abstentionsAllowed,
        points =
            if (formatData.hasCorrectAnswer()) QuestionnaireContent.calculateBasePoints(weight)
            else 0)
  }

  /** Null for an answer to a content which takes none; that has been logged then. */
  fun mapAnswer(answer: AnswerV3, content: ContentV3, mappedContent: MappedContent): MappedAnswer? {
    val mapper = answerMappers[content.format]
    if (mapper == null) {
      logger.warn("Answer {} dropped: content {} takes no answers.", answer.id, content.id)
      return null
    }
    val formatData = mapper(answer, mappedContent)
    val result =
        if (formatData == null) AnswerResultState.ABSTAINED
        else keptResult(answer) ?: mappedContent.formatData.evaluateAnswer(formatData)
    return MappedAnswer(
        formatData = formatData,
        result = result,
        points =
            answer.points
                .takeIf { formatData != null && it > 0 }
                ?.coerceAtMost(Short.MAX_VALUE.toInt()),
        durationMs = answer.durationMs.takeIf { it > 0 || mappedContent.duration != null },
        hidden = answer.hidden)
  }

  fun truncateName(id: String, name: String): String {
    val trimmed = name.trim()
    if (trimmed.length <= Questionnaire.MAX_NAME_LENGTH) return trimmed
    logger.warn("Name of {} truncated.", id)
    return trimmed.take(Questionnaire.MAX_NAME_LENGTH)
  }

  private fun keptResult(answer: AnswerV3): AnswerResultState? =
      AnswerResultState.entries.find { it.name == answer.result }?.takeIf { it in RESULTS_KEPT }

  private fun flashcard(content: ContentV3): ContentFormatData? {
    val answer = content.additionalText
    if (answer.isNullOrBlank()) return skipContent(content, "the flashcard's back is blank")
    if (answer.length <= FlashcardContentFormatData.MAX_ANSWER_LENGTH) {
      return FlashcardContentFormatData(answer)
    }
    logger.warn("Back of flashcard {} truncated.", content.id)
    return FlashcardContentFormatData(answer.take(FlashcardContentFormatData.MAX_ANSWER_LENGTH))
  }

  private fun scale(content: ContentV3): ContentFormatData? {
    val template =
        ScaleContentFormatData.Template.entries.find { it.name == content.optionTemplate }
    return when {
      template == null -> skipContent(content, "unknown scale ${content.optionTemplate}")
      content.optionCount == ScaleContentFormatData.OPTION_COUNT_WITH_NEUTRAL ->
          ScaleContentFormatData(template, true)
      content.optionCount == ScaleContentFormatData.OPTION_COUNT_WITHOUT_NEUTRAL ->
          ScaleContentFormatData(template, false)
      else -> skipContent(content, "scale with ${content.optionCount} options")
    }
  }

  private fun sort(content: ContentV3): ContentFormatData {
    val options = labels(content)
    if (content.correctOptionIndexes.sorted() == options.indices.toList()) {
      return SortContentFormatData(options, content.correctOptionIndexes)
    }
    logger.warn("Correct order of content {} replaced by the option order.", content.id)
    return SortContentFormatData(options, options.indices.toList())
  }

  /**
   * v4 stores the options of a sort content in a random order, so that their order does not give
   * the solution away. The order is derived from the content's ID, so every copy of a content and
   * every run gets the same one. Returns the v4 index of each v3 option along with the format data.
   */
  private fun shuffleSortOptions(
      content: ContentV3,
      formatData: ContentFormatData
  ): Pair<ContentFormatData, List<Int>?> {
    if (formatData !is SortContentFormatData) return formatData to null
    // The v3 index of the option stored at each v4 index.
    val storedOrder = formatData.options.indices.shuffled(Random(content.id.hashCode()))
    val v4Indexes = MutableList(storedOrder.size) { 0 }
    storedOrder.forEachIndexed { v4Index, v3Index -> v4Indexes[v3Index] = v4Index }
    val shuffled =
        SortContentFormatData(
            storedOrder.map { formatData.options[it] },
            formatData.correctOrder?.map { v4Indexes[it] })
    return shuffled to v4Indexes
  }

  private fun prioritization(answer: AnswerV3): AnswerFormatData? {
    val assignedPoints = answer.assignedPoints.ifEmpty { null } ?: return null
    val sum = assignedPoints.sum()
    if (sum == PrioritizationContentFormatData.ASSIGNABLE_POINTS) {
      return PrioritizationAnswerFormatData(assignedPoints)
    }
    logger.debug("Answer {} rescaled from {} points.", answer.id, sum)
    return PrioritizationAnswerFormatData(rescaleToAssignablePoints(assignedPoints))
  }

  fun logDroppedTextSummary() {
    if (droppedSubjects > 0) logger.warn("Subjects dropped for {} contents.", droppedSubjects)
    if (droppedAdditionalTexts > 0) {
      logger.warn("Additional texts dropped for {} contents.", droppedAdditionalTexts)
    }
  }

  private fun logDroppedTexts(content: ContentV3) {
    val subject = content.subject
    if (!subject.isNullOrBlank() && subject != SUBJECT_LEGACY_PLACEHOLDER) {
      logger.debug("Subject of content {} dropped.", content.id)
      droppedSubjects++
    }
    if (content.format != "FLASHCARD" && !content.additionalText.isNullOrBlank()) {
      logger.debug("Additional text of content {} dropped.", content.id)
      droppedAdditionalTexts++
    }
  }

  private fun validate(content: ContentV3, formatData: ContentFormatData) {
    try {
      formatData.validate()
    } catch (e: ContentFormatDataInvalidException) {
      logger.warn("Content {} migrated with invalid format data: {}", content.id, e.message)
    }
  }

  private fun truncateBody(content: ContentV3): String {
    val body = content.body.orEmpty()
    if (body.length <= QuestionnaireContent.MAX_BODY_LENGTH) return body
    logger.warn("Body of content {} truncated.", content.id)
    return body.take(QuestionnaireContent.MAX_BODY_LENGTH)
  }

  private fun <T> skipContent(content: ContentV3, reason: String): T? {
    logger.warn("Content {} skipped: {}.", content.id, reason)
    return null
  }

  companion object {
    fun questionnaireType(groupType: String?): QuestionnaireType =
        QuestionnaireType.entries.find { it.name == groupType } ?: QuestionnaireType.MIXED

    /** v3 binary contents have the options yes and no, in that order. */
    private fun isYes(indexes: List<Int>): Boolean? =
        indexes.firstOrNull()?.let { it == BINARY_YES_INDEX }

    private fun labels(content: ContentV3): List<String> = content.options.map { it.label }

    private fun <T : KeywordBanning> withBannedKeywords(formatData: T, content: ContentV3): T {
      formatData.bannedKeywords = content.bannedKeywords.toMutableList()
      return formatData
    }

    /**
     * Scales [points] to the v4 budget, rounding by the largest remainder so that the sum is exact.
     * Ties go to the earlier option.
     */
    fun rescaleToAssignablePoints(points: List<Int>): List<Int> {
      val total = points.sum()
      if (total <= 0) return points
      val budget = PrioritizationContentFormatData.ASSIGNABLE_POINTS
      val exact = points.map { it.toDouble() * budget / total }
      val floors = exact.map { floor(it).toInt() }
      val roundedUp =
          exact.indices.sortedByDescending { exact[it] - floors[it] }.take(budget - floors.sum())
      return floors.mapIndexed { index, floor -> if (index in roundedUp) floor + 1 else floor }
    }
  }
}
