/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.config

import org.springframework.boot.autoconfigure.condition.ConditionalOnBooleanProperty
import org.springframework.context.annotation.Configuration
import org.springframework.scheduling.annotation.EnableScheduling

// Switched off only by tests; under AOT the condition is evaluated at build time.
@Configuration(proxyBeanMethods = false)
@ConditionalOnBooleanProperty("tasks.enabled", matchIfMissing = true)
@EnableScheduling
class SchedulingConfiguration
