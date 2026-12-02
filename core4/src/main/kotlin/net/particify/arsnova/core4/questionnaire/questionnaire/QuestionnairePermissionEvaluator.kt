/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.questionnaire

import java.util.UUID
import kotlin.reflect.KClass
import net.particify.arsnova.core4.questionnaire.exception.QuestionnaireNotFoundException
import net.particify.arsnova.core4.questionnaire.template.TemplatePermissionEvaluator
import net.particify.arsnova.core4.security.DomainPermissionEvaluation
import net.particify.arsnova.core4.security.DomainPermissionEvaluator
import org.slf4j.LoggerFactory
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Component

@Component
class QuestionnairePermissionEvaluator(
    private val questionnaireRepository: QuestionnaireRepository,
    private val templatePermissionEvaluator: TemplatePermissionEvaluator,
) : DomainPermissionEvaluator<Questionnaire> {
  private val logger = LoggerFactory.getLogger(this::class.java)

  override fun hasPermission(
      userId: UUID,
      targetDomainObject: Questionnaire,
      permission: Any
  ): DomainPermissionEvaluation {
    logger.debug("hasPermission({}, {}, {})", userId, targetDomainObject, permission)
    val roomId = targetDomainObject.roomId
    return if (roomId == null) templatePermission(userId, targetDomainObject, permission)
    else roomPermission(targetDomainObject, roomId, permission)
  }

  private fun roomPermission(
      questionnaire: Questionnaire,
      roomId: UUID,
      permission: Any
  ): DomainPermissionEvaluation {
    val parentPermission =
        when (permission) {
          "write" -> "write"
          // Moderators may open what they can list, unpublished questionnaires included.
          "read" -> if (isReadableByParticipants(questionnaire)) "read" else "moderate"
          "moderate" -> "moderate"
          // Participants only see the leaderboard of a published questionnaire which enables it,
          // while moderators see it throughout, as they do the statistics.
          "readLeaderboard" ->
              if (isLeaderboardReadableByParticipants(questionnaire)) "read" else "moderate"
          "delete" -> "write"
          else -> return DomainPermissionEvaluation(false)
        }
    return DomainPermissionEvaluation(
        null, DomainPermissionEvaluation.PermissionReference("Room", roomId, parentPermission))
  }

  /**
   * A room-less questionnaire holds a template's contents, so the template decides. It is never
   * published itself, so the published-dependent mapping of [roomPermission] does not apply.
   */
  private fun templatePermission(
      userId: UUID,
      questionnaire: Questionnaire,
      permission: Any
  ): DomainPermissionEvaluation {
    val templatePermission =
        when (permission) {
          "read" -> "read"
          // A template has no moderators, so whoever may edit it moderates it.
          "moderate" -> "write"
          "write" -> "write"
          else -> return DomainPermissionEvaluation(false)
        }
    val template = templatePermissionEvaluator.findOneByKey(questionnaire.id!!)
    return templatePermissionEvaluator.hasPermission(userId, template, templatePermission)
  }

  /**
   * Whether participants may read [questionnaire], decided from the entity alone, for subscribers
   * who re-check a questionnaire they have been handed rather than reading it again. A template is
   * readable by its readers whether published or not.
   */
  fun isReadableByParticipants(questionnaire: Questionnaire): Boolean =
      questionnaire.isRoomless() || questionnaire.published

  /** Whether participants may read the leaderboard of [questionnaire], from the entity alone. */
  fun isLeaderboardReadableByParticipants(questionnaire: Questionnaire): Boolean =
      questionnaire.published && questionnaire.leaderboardEnabled == true

  override fun findOneByKey(key: Any): Questionnaire {
    check(key is UUID) { "Excepted key to be of type UUID." }
    return questionnaireRepository.findByIdOrNull(key) ?: throw QuestionnaireNotFoundException(key)
  }

  override fun supports(clazz: KClass<out Any>) = clazz == Questionnaire::class

  override fun supports(className: String) = className == "Questionnaire"
}
