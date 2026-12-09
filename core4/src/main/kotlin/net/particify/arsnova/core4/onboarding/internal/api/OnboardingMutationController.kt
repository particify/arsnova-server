/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.onboarding.internal.api

import jakarta.validation.Valid
import net.particify.arsnova.core4.onboarding.OnboardingService
import net.particify.arsnova.core4.room.Room
import net.particify.arsnova.core4.user.AuthenticatedUser
import org.springframework.graphql.data.method.annotation.Argument
import org.springframework.graphql.data.method.annotation.MutationMapping
import org.springframework.graphql.data.method.annotation.SchemaMapping
import org.springframework.security.access.prepost.PreAuthorize
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.stereotype.Controller

@Controller
@SchemaMapping(typeName = "Mutation")
class OnboardingMutationController(private val onboardingService: OnboardingService) {
  @MutationMapping
  @PreAuthorize("hasRole('ROOM_CREATOR')")
  fun createOnboardingRoom(
      @Argument @Valid input: CreateOnboardingRoomInput,
      @AuthenticationPrincipal user: AuthenticatedUser
  ): Room = onboardingService.createRoom(input.feature, input.language, input.name, user.id)
}
