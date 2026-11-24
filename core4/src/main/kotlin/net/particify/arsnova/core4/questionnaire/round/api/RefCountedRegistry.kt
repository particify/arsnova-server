/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire.round.api

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicReference

/**
 * Holds one shared value per key, such as a stream all subscribers of the key share, for as long as
 * it is in use. A value unregisters itself, e.g. once its last subscriber has left, so that keys
 * nobody uses anymore do not accumulate. It does so by identity: a replacement created for the same
 * key in the meantime has to survive.
 */
class RefCountedRegistry<K : Any, V : Any> {
  private val values = ConcurrentHashMap<K, V>()

  /**
   * Returns the value of [key], created by [create] if there is none. [create] is handed the
   * function unregistering the value it creates, which must not be called during [create] itself.
   */
  fun computeIfAbsent(key: K, create: (unregister: () -> Unit) -> V): V =
      values.computeIfAbsent(key) {
        val created = AtomicReference<V>()
        create { values.remove(key, created.get()) }.also { created.set(it) }
      }

  fun isRegistered(key: K): Boolean = values.containsKey(key)
}
