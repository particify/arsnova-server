/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.content.api

import java.util.UUID
import net.particify.arsnova.core4.common.TextRenderingService
import net.particify.arsnova.core4.common.TextRenderingService.TextRenderingOptions
import net.particify.arsnova.core4.questionnaire.answer.AnswerRepository
import net.particify.arsnova.core4.questionnaire.answer.AnswerResultState
import net.particify.arsnova.core4.questionnaire.content.AnswerOption
import net.particify.arsnova.core4.questionnaire.content.ChoiceContentFormatData
import net.particify.arsnova.core4.questionnaire.content.Content
import net.particify.arsnova.core4.questionnaire.content.ContentServiceImpl
import net.particify.arsnova.core4.questionnaire.content.FlashcardContentFormatData
import net.particify.arsnova.core4.questionnaire.content.PrioritizationContentFormatData
import net.particify.arsnova.core4.questionnaire.content.SolutionVisibility
import net.particify.arsnova.core4.questionnaire.content.SortContentFormatData
import net.particify.arsnova.core4.questionnaire.exception.ContentNotFoundException
import org.springframework.data.domain.ScrollPosition
import org.springframework.data.domain.Window
import org.springframework.data.repository.findByIdOrNull
import org.springframework.graphql.data.method.annotation.Argument
import org.springframework.graphql.data.method.annotation.LocalContextValue
import org.springframework.graphql.data.method.annotation.QueryMapping
import org.springframework.graphql.data.method.annotation.SchemaMapping
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.stereotype.Controller

@Controller
@PreAuthorize("hasRole('USER')")
@SchemaMapping(typeName = "Query")
class ContentQueryController(
    private val contentServiceImpl: ContentServiceImpl,
    private val textRenderingService: TextRenderingService,
    private val answerRepository: AnswerRepository,
    private val solutionVisibility: SolutionVisibility
) {

  @QueryMapping
  @PreAuthorize("hasPermission(#questionnaireId, 'Questionnaire', 'moderate')")
  fun questionnaireContentsByQuestionnaireId(@Argument questionnaireId: UUID): Window<Content> {
    return contentServiceImpl.findByQuestionnaireIdOrderByPosition(
        questionnaireId, ScrollPosition.offset())
  }

  @QueryMapping
  @PreAuthorize("hasPermission(#questionnaireId, 'Questionnaire', 'read')")
  fun questionnairePublishedContentsByQuestionnaireId(
      @Argument questionnaireId: UUID
  ): Window<Content> {
    return contentServiceImpl.findByQuestionnaireIdOrderByPositionForCurrentUser(
        questionnaireId, ScrollPosition.offset())
  }

  @SchemaMapping(typeName = "Content")
  fun bodyRendered(content: Content): String? {
    return textRenderingService.renderText(content.body, TextRenderingOptions.EXTENDED_MARKDOWN)
  }

  @SchemaMapping(typeName = "FlashcardContentFormatData")
  fun answerRendered(formatData: FlashcardContentFormatData): String? {
    return textRenderingService.renderText(
        formatData.answer, TextRenderingOptions.EXTENDED_MARKDOWN)
  }

  @SchemaMapping(typeName = "ChoiceContentFormatData")
  fun options(formatData: ChoiceContentFormatData): List<AnswerOption> =
      answerOptions(formatData.options)

  @SchemaMapping(typeName = "PrioritizationContentFormatData", field = "options")
  fun prioritizationOptions(formatData: PrioritizationContentFormatData): List<AnswerOption> =
      answerOptions(formatData.options)

  @SchemaMapping(typeName = "SortContentFormatData", field = "options")
  fun sortOptions(formatData: SortContentFormatData): List<AnswerOption> =
      answerOptions(formatData.options)

  private fun answerOptions(labels: List<String>): List<AnswerOption> =
      labels.map { AnswerOption(label = it, labelRendered = textRenderingService.renderText(it)) }

  /**
   * The counts are null for a reader who may not see them yet, not zero. Statistics in the local
   * context have been read and cut to the reader already, see [ContentSnapshot].
   */
  @SchemaMapping(typeName = "Content")
  fun answerCount(
      content: Content,
      @LocalContextValue(name = ContentStatistics.LOCAL_CONTEXT_KEY, required = false)
      statistics: ContentStatistics? = null
  ): Int? {
    if (statistics != null) return statistics.answerCount
    if (!solutionVisibility.maySeeStatistics(content)) return null
    return content.activeRound?.id?.let { answerRepository.countByRoundIdAndHiddenFalse(it) } ?: 0
  }

  @SchemaMapping(typeName = "Content")
  fun abstentionCount(
      content: Content,
      @LocalContextValue(name = ContentStatistics.LOCAL_CONTEXT_KEY, required = false)
      statistics: ContentStatistics? = null
  ): Int? {
    if (statistics != null) return statistics.abstentionCount
    if (!solutionVisibility.maySeeStatistics(content)) return null
    return countByResult(content, AnswerResultState.ABSTAINED)
  }

  @SchemaMapping(typeName = "Content")
  fun correctAnswerCount(
      content: Content,
      @LocalContextValue(name = ContentStatistics.LOCAL_CONTEXT_KEY, required = false)
      statistics: ContentStatistics? = null
  ): Int? {
    if (statistics != null) return statistics.correctAnswerCount
    if (!solutionVisibility.maySeeSolution(content)) return null
    return countByResult(content, AnswerResultState.CORRECT)
  }

  private fun countByResult(content: Content, result: AnswerResultState): Int =
      content.activeRound?.id?.let {
        answerRepository.countByRoundIdAndHiddenFalseAndResult(it, result)
      } ?: 0

  @SchemaMapping(typeName = "Content")
  fun hasCorrectAnswer(content: Content): Boolean {
    return content.formatData!!.hasCorrectAnswer()
  }

  @SchemaMapping
  @PreAuthorize("hasPermission(#id, 'Content', 'read')")
  fun questionnaireContentById(@Argument id: UUID): Content {
    return contentServiceImpl.findByIdOrNull(id) ?: throw ContentNotFoundException(id)
  }
}
