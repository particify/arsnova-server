/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future

/**
 * Runs [fetch] for up to [window] scheduled items ahead of the one being taken, on virtual threads,
 * and hands out the results in the order the items are taken. [fetch] must not touch the
 * persistence context or the transaction, which belong to the taking thread.
 */
class Prefetcher<T, R>(private val window: Int, private val fetch: (T) -> R) : AutoCloseable {
  private val executor =
      Executors.newThreadPerTaskExecutor(Thread.ofVirtual().name("v3-prefetch-", 0).factory())
  private val queue = ArrayDeque<Entry<T, R>>()

  fun schedule(items: List<T>) {
    items.forEach { queue.addLast(Entry(it)) }
    submitWindow()
  }

  /**
   * The result for [item], which fails with the exception [fetch] failed with. Scheduled items
   * before it were not needed, so their results are discarded. An item which was not scheduled is
   * fetched on the calling thread, and leaves the scheduled ones alone.
   */
  fun take(item: T): R {
    if (queue.none { it.item == item }) return fetch(item)
    while (queue.first().item != item) {
      queue.removeFirst().future?.cancel(true)
    }
    val future = queue.removeFirst().future
    submitWindow()
    return if (future != null) await(future) else fetch(item)
  }

  /** In-flight requests are abandoned rather than awaited, as the step is over. */
  override fun close() {
    queue.forEach { it.future?.cancel(true) }
    queue.clear()
    executor.shutdownNow()
  }

  private fun submitWindow() {
    queue
        .asSequence()
        .take(window)
        .filter { it.future == null }
        .forEach { entry -> entry.future = executor.submit<R> { fetch(entry.item) } }
  }

  private fun await(future: Future<R>): R =
      try {
        future.get()
      } catch (e: ExecutionException) {
        throw e.cause ?: e
      }

  private class Entry<T, R>(val item: T) {
    var future: Future<R>? = null
  }
}
