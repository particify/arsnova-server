/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.onboarding.internal

import java.util.UUID
import net.particify.arsnova.core4.onboarding.OnboardingFeature
import net.particify.arsnova.core4.onboarding.OnboardingService
import net.particify.arsnova.core4.questionnaire.TemplateRoomCopyService
import net.particify.arsnova.core4.room.Room
import net.particify.arsnova.core4.room.RoomService
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

private const val FALLBACK_LANGUAGE = "en"

@Service
class OnboardingServiceImpl(
    private val onboardingProperties: OnboardingProperties,
    private val roomService: RoomService,
    private val templateRoomCopyService: TemplateRoomCopyService,
) : OnboardingService {
  @Transactional
  override fun createRoom(
      feature: OnboardingFeature,
      language: String,
      name: String,
      ownerId: UUID
  ): Room {
    val room = roomService.createRoom(name, ownerId)
    if (feature.usesTemplate) {
      templateRoomCopyService.copyFirstPublishedTemplateToRoom(
          findTemplateIds(feature, language), room.id!!)
    }
    return room
  }

  override fun findTemplateLanguages(): Map<OnboardingFeature, List<String>> =
      onboardingProperties.templates
          .filterKeys { it.usesTemplate }
          .mapValues { it.value.keys.sorted() }
          .toSortedMap()

  /**
   * The template configured for [language], then the English one, so that a template which has been
   * unpublished or deleted since it was configured falls back as a missing one does.
   */
  private fun findTemplateIds(feature: OnboardingFeature, language: String): List<UUID> {
    val templates = onboardingProperties.templates[feature].orEmpty()
    return listOfNotNull(templates[language], templates[FALLBACK_LANGUAGE]).distinct()
  }
}
