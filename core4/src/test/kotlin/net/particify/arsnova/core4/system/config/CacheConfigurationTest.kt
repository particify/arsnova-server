/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.config

import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.cache.support.SimpleCacheManager

class CacheConfigurationTest {
  @Test
  fun shouldProvideOnlyTheConfiguredCaches() {
    val cacheManager =
        CacheConfiguration().cacheManager(CacheProperties(mapOf("configured" to "maximumSize=10")))
    (cacheManager as SimpleCacheManager).afterPropertiesSet()
    Assertions.assertNotNull(cacheManager.getCache("configured"))
    Assertions.assertNull(cacheManager.getCache("unconfigured"))
  }
}
