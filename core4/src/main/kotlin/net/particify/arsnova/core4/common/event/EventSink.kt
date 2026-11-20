/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.common.event

import org.slf4j.LoggerFactory
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import reactor.core.publisher.Flux
import reactor.core.publisher.Sinks
import reactor.util.concurrent.Queues

/**
 * Hands events to the subscribers of [asFlux], e.g. GraphQL subscriptions. Events are published on
 * many threads at once, while a sink rejects an emission concurrent to another one, so emissions
 * are serialized per sink.
 *
 * The subscribers run on the publishing thread, one after the other, while the emission holds the
 * sink's lock, typically right after a commit, while that thread still holds its database
 * connection. Whatever a subscriber does there delays the publisher and every other publisher of
 * the sink, so it must not block: a subscriber that reads from the database or calls another
 * service moves that work to another scheduler first, or samples the events. That includes the
 * field resolvers a GraphQL subscription selects, e.g. `Post.userVote` queries the database, so
 * subscriptions must not select it.
 *
 * @param name what the events are, for logging
 * @param describe what identifies an event in the log, e.g. the id of an entity
 */
class EventSink<T : Any>
private constructor(
    private val name: String,
    private val sink: Sinks.Many<T>,
    private val describe: (T) -> Any?,
) {
  companion object {
    /** How many events the slowest subscriber may fall behind before events are dropped. */
    val BUFFER_SIZE: Int = Queues.SMALL_BUFFER_SIZE

    /**
     * Buffers the events a subscriber has not requested yet, up to [BUFFER_SIZE] for the slowest
     * one. Once the buffer is full, an event is dropped for every subscriber, and the drop is
     * logged. The buffer also fills while nobody is subscribed, and the next subscriber gets what
     * it holds.
     */
    fun <T : Any> create(name: String, describe: (T) -> Any? = { it }): EventSink<T> =
        EventSink(name, Sinks.many().multicast().onBackpressureBuffer(BUFFER_SIZE, false), describe)

    /**
     * Buffers nothing: a subscriber which has not requested an event misses it, and nobody gets
     * what was published while nobody was subscribed. For events whose subscribers always have
     * demand, e.g. because they sample them, and which concern nobody once missed, like a deletion.
     */
    fun <T : Any> bestEffort(name: String, describe: (T) -> Any? = { it }): EventSink<T> =
        EventSink(name, Sinks.many().multicast().directBestEffort(), describe)
  }

  private val logger = LoggerFactory.getLogger(javaClass)

  private val lock = Any()

  /**
   * Publishes once the current transaction has committed, and not at all if it rolls back.
   * Subscribers react by reading the changed data, so an event published before the commit could
   * make them read the state without the change and keep showing it. Without a transaction it is
   * published right away.
   *
   * Called while the transaction's after-commit callbacks run, the event is lost, since callbacks
   * registered by then are not invoked any more.
   *
   * [prepare] runs right before the event is published, outside the sink's lock, e.g. to fill a
   * cache the subscribers read from. If it fails, the failure is logged and the event published
   * anyway.
   */
  fun publishAfterCommit(event: T, prepare: (T) -> Unit = {}) {
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.registerSynchronization(
          object : TransactionSynchronization {
            override fun afterCommit() = prepareAndPublish(event, prepare)
          })
    } else {
      prepareAndPublish(event, prepare)
    }
  }

  // Preparing is an optimization for the subscribers, so whatever it throws must not lose the
  // event.
  @Suppress("TooGenericExceptionCaught")
  private fun prepareAndPublish(event: T, prepare: (T) -> Unit) {
    try {
      prepare(event)
    } catch (e: RuntimeException) {
      logger.warn("Failed to prepare {} event {}", name, describe(event), e)
    }
    publish(event)
  }

  fun publish(event: T) {
    val result = synchronized(lock) { sink.tryEmitNext(event) }
    if (result.isFailure && result != Sinks.EmitResult.FAIL_ZERO_SUBSCRIBER) {
      logger.warn("Dropped {} event {}: {}", name, describe(event), result)
    }
  }

  /** The events, delivered on the publishing thread, see [EventSink]. */
  fun asFlux(): Flux<T> = sink.asFlux()
}
