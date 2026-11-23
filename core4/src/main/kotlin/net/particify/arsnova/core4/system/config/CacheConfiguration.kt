/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.config

import com.github.benmanes.caffeine.cache.Caffeine
import org.springframework.cache.CacheManager
import org.springframework.cache.annotation.EnableCaching
import org.springframework.cache.caffeine.CaffeineCache
import org.springframework.cache.support.SimpleCacheManager
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration

/**
 * Provides the caches configured in `cache.specs`, and no others, so that no cache is created on
 * demand without bounds. While this cache manager exists, Spring Boot silently ignores everything
 * under `spring.cache`. Several instances of the service may run, and each one only evicts its own
 * entries, so a cache may only hold data keyed by its content, which cannot go stale, or data with
 * a short time to live. Every cache records statistics, which Spring Boot exposes as cache metrics.
 */
@Configuration
@EnableCaching
class CacheConfiguration {
  @Bean
  fun cacheManager(properties: CacheProperties): CacheManager {
    val cacheManager = SimpleCacheManager()
    cacheManager.setCaches(properties.specs.map { (name, spec) -> createCache(name, spec) })
    return cacheManager
  }

  private fun createCache(name: String, spec: String): CaffeineCache =
      CaffeineCache(name, Caffeine.from(spec).recordStats().build(), false)
}
