/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.common.event

import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import reactor.core.publisher.Flux

private const val TIMEOUT_SECONDS = 10L

/**
 * Collects what a subscription to an [EventSink] receives. [get] publishes a sentinel first and
 * waits for it, so that it also holds once the events leave the publishing thread: each subscriber
 * gets the events in the order they were published, so the ones published before the sentinel have
 * arrived by then. The sentinel has to be published right away, i.e. outside a transaction.
 */
class ReceivedEvents<T : Any>(flux: Flux<T>, private val publishSentinel: () -> T) : AutoCloseable {
  private val queue = LinkedBlockingQueue<T>()
  private val received = mutableListOf<T>()
  private val subscription = flux.subscribe(queue::add)

  /** Every event received since subscribing, except the sentinels. */
  fun get(): List<T> {
    val sentinel = publishSentinel()
    while (true) {
      val event =
          checkNotNull(queue.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS)) { "No sentinel received" }
      if (event == sentinel) return received.toList()
      received.add(event)
    }
  }

  override fun close() = subscription.dispose()
}
