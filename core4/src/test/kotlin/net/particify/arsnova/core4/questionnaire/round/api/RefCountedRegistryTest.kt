/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.round.api

import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test

class RefCountedRegistryTest {
  private val registry = RefCountedRegistry<String, Any>()

  @Test
  fun shouldCreateOneValuePerKey() {
    val value = registry.computeIfAbsent("key") { Any() }

    Assertions.assertSame(value, registry.computeIfAbsent("key") { Any() })
    Assertions.assertNotSame(value, registry.computeIfAbsent("other") { Any() })
  }

  @Test
  fun shouldUnregisterTheValueItWasHandedFor() {
    lateinit var unregister: () -> Unit
    val value =
        registry.computeIfAbsent("key") {
          unregister = it
          Any()
        }

    unregister()

    Assertions.assertFalse(registry.isRegistered("key"))
    Assertions.assertNotSame(value, registry.computeIfAbsent("key") { Any() })
  }

  /** A value ending after its replacement was created must not unregister the replacement. */
  @Test
  fun shouldKeepAReplacementCreatedInTheMeantime() {
    val unregisters = mutableListOf<() -> Unit>()
    registry.computeIfAbsent("key") {
      unregisters.add(it)
      Any()
    }
    unregisters.first()()
    val replacement =
        registry.computeIfAbsent("key") {
          unregisters.add(it)
          Any()
        }

    unregisters.first()()

    Assertions.assertSame(replacement, registry.computeIfAbsent("key") { Any() })
  }
}
