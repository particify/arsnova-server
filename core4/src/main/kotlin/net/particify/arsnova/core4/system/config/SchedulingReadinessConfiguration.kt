/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.config

import org.springframework.boot.availability.ApplicationAvailability
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.SchedulingConfigurer

@Configuration(proxyBeanMethods = false)
class SchedulingReadinessConfiguration {
  // Wraps the scheduler the registrar already has rather than a TaskScheduler bean, so it keeps
  // resolving qualified schedulers, and it applies to every registered task, including those of
  // Spring Modulith Moments.
  @Bean
  fun readinessGatedSchedulingConfigurer(availability: ApplicationAvailability) =
      SchedulingConfigurer { registrar ->
        registrar.setScheduler(
            ReadinessGatedTaskScheduler(checkNotNull(registrar.scheduler), availability))
      }
}
