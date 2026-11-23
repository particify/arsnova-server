/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.config

import org.springframework.boot.context.properties.ConfigurationProperties

/** @param specs a Caffeine spec per cache name */
@ConfigurationProperties(prefix = "cache")
data class CacheProperties(val specs: Map<String, String> = emptyMap())
