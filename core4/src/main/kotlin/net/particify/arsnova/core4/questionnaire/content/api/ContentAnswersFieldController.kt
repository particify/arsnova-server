/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.content.api

import graphql.schema.DataFetchingEnvironment
import java.util.UUID
import java.util.concurrent.CompletableFuture
import net.particify.arsnova.core4.questionnaire.answer.AnswerRepository
import net.particify.arsnova.core4.questionnaire.content.Content
import org.springframework.graphql.data.method.annotation.LocalContextValue
import org.springframework.graphql.data.method.annotation.SchemaMapping
import org.springframework.graphql.execution.BatchLoaderRegistry
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.stereotype.Controller
import reactor.core.publisher.Mono

private const val HAS_ANSWERS_LOADER = "contentHasAnswers"

@Controller
@PreAuthorize("hasRole('USER')")
class ContentAnswersFieldController(
    private val answerRepository: AnswerRepository,
    batchLoaderRegistry: BatchLoaderRegistry
) {
  init {
    batchLoaderRegistry
        .forTypePair(UUID::class.java, Boolean::class.javaObjectType)
        .withName(HAS_ANSWERS_LOADER)
        .registerMappedBatchLoader { contentIds, _ ->
          Mono.fromCallable { findHasAnswers(contentIds) }
        }
  }

  /**
   * Same query as the server-side edit lock, across every round and hidden answers alike, batched
   * over the contents of a response. Statistics in the local context carry the value already.
   *
   * A schema mapping with a data loader of its own rather than a batch mapping, since a batch
   * mapping is handed the contents alone, without the local context of each.
   */
  @SchemaMapping(typeName = "Content")
  fun hasAnswers(
      content: Content,
      @LocalContextValue(name = ContentStatistics.LOCAL_CONTEXT_KEY, required = false)
      statistics: ContentStatistics?,
      environment: DataFetchingEnvironment
  ): CompletableFuture<Boolean> {
    if (statistics != null) return CompletableFuture.completedFuture(statistics.hasAnswers)
    return environment.getDataLoader<UUID, Boolean>(HAS_ANSWERS_LOADER)!!.load(content.id!!)
  }

  fun findHasAnswers(contentIds: Collection<UUID>): Map<UUID, Boolean> {
    val withAnswers = answerRepository.findContentIdsWithAnswers(contentIds)
    return contentIds.associateWith { it in withAnswers }
  }
}
