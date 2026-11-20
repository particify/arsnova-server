/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.common.event

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.reactivestreams.Subscription
import org.slf4j.LoggerFactory
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import org.springframework.transaction.support.TransactionSynchronizationUtils
import reactor.core.Disposable
import reactor.core.publisher.BaseSubscriber

private const val THREAD_COUNT = 8
private const val EVENTS_PER_THREAD = 100
private const val TIMEOUT_SECONDS = 10L
private const val SENTINEL = -1

class EventSinkTest {
  private val eventSink = EventSink.create<Int>("test") { "#$it" }
  private val received = LinkedBlockingQueue<Int>()
  private val logEvents = ListAppender<ILoggingEvent>()
  private val logger = LoggerFactory.getLogger(EventSink::class.java) as Logger
  private val subscriptions = mutableListOf<Disposable>()

  @BeforeEach
  fun captureLog() {
    logEvents.start()
    logger.addAppender(logEvents)
  }

  @AfterEach
  fun cleanUp() {
    logger.detachAppender(logEvents)
    subscriptions.forEach { it.dispose() }
    if (TransactionSynchronizationManager.isSynchronizationActive()) {
      TransactionSynchronizationManager.clearSynchronization()
    }
  }

  private fun subscribe(onNext: (Int) -> Unit = {}) {
    subscriptions.add(
        eventSink.asFlux().subscribe {
          onNext(it)
          received.add(it)
        })
  }

  private fun take(): Int? = received.poll(TIMEOUT_SECONDS, TimeUnit.SECONDS)

  /**
   * The events received until a sentinel published now arrives. Each subscriber gets the events in
   * the order they were published, so nothing published before the sentinel is still on its way.
   */
  private fun receivedSoFar(): List<Int> {
    eventSink.publish(SENTINEL)
    return generateSequence { take() }.takeWhile { it != SENTINEL }.toList()
  }

  private fun warnings() = logEvents.list.map { it.formattedMessage }

  @Test
  fun shouldDeliverEveryEventPublishedConcurrently() {
    subscribe()
    val start = CountDownLatch(1)
    val executor = Executors.newFixedThreadPool(THREAD_COUNT)
    try {
      repeat(THREAD_COUNT) {
        executor.execute {
          start.await()
          repeat(EVENTS_PER_THREAD) { eventSink.publish(it) }
        }
      }
      start.countDown()
      executor.shutdown()
      Assertions.assertTrue(executor.awaitTermination(TIMEOUT_SECONDS, TimeUnit.SECONDS))
    } finally {
      executor.shutdownNow()
    }

    Assertions.assertEquals(THREAD_COUNT * EVENTS_PER_THREAD, receivedSoFar().size)
    Assertions.assertEquals(emptyList<String>(), warnings())
  }

  @Test
  fun shouldDeliverOnThePublishingThread() {
    val deliveryThreads = mutableListOf<Thread>()
    subscribe { deliveryThreads.add(Thread.currentThread()) }

    eventSink.publish(1)

    Assertions.assertEquals(listOf(1), received.toList())
    Assertions.assertEquals(listOf(Thread.currentThread()), deliveryThreads)
  }

  /** The buffer holds what a subscriber has not requested yet; beyond it, events are dropped. */
  @Test
  fun shouldReportEventsDroppedForASubscriberWithoutDemand() {
    val idle =
        object : BaseSubscriber<Int>() {
          override fun hookOnSubscribe(subscription: Subscription) = Unit

          override fun hookOnNext(value: Int) {
            received.add(value)
          }
        }
    eventSink.asFlux().subscribe(idle)
    subscriptions.add(idle)
    val buffered = (0 until EventSink.BUFFER_SIZE)
    buffered.forEach { eventSink.publish(it) }
    Assertions.assertEquals(emptyList<String>(), warnings())

    eventSink.publish(EventSink.BUFFER_SIZE)

    Assertions.assertEquals(
        listOf("Dropped test event #${EventSink.BUFFER_SIZE}: FAIL_OVERFLOW"), warnings())
    idle.requestUnbounded()
    Assertions.assertEquals(buffered.toList(), received.toList())
  }

  @Test
  fun shouldPublishAfterCommitOnlyOnceCommitted() {
    subscribe()
    TransactionSynchronizationManager.initSynchronization()
    eventSink.publishAfterCommit(1)
    Assertions.assertEquals(emptyList<Int>(), receivedSoFar())

    TransactionSynchronizationUtils.triggerAfterCommit()

    Assertions.assertEquals(listOf(1), receivedSoFar())
  }

  @Test
  fun shouldNotPublishAfterCommitOnRollback() {
    subscribe()
    TransactionSynchronizationManager.initSynchronization()
    eventSink.publishAfterCommit(1)
    TransactionSynchronizationUtils.triggerAfterCompletion(
        TransactionSynchronization.STATUS_ROLLED_BACK)

    Assertions.assertEquals(emptyList<Int>(), receivedSoFar())
  }

  @Test
  fun shouldPublishAfterCommitRightAwayWithoutTransaction() {
    subscribe()
    eventSink.publishAfterCommit(1)

    Assertions.assertEquals(listOf(1), receivedSoFar())
  }

  @Test
  fun shouldHandTheFirstSubscriberWhatWasPublishedWithoutSubscribers() {
    eventSink.publish(1)
    subscribe()

    Assertions.assertEquals(listOf(1), receivedSoFar())
  }

  @Test
  fun shouldKeepNothingForLaterSubscribersOfABestEffortSink() {
    val bestEffort = EventSink.bestEffort<Int>("best effort")
    bestEffort.publish(1)
    val late = mutableListOf<Int>()
    subscriptions.add(bestEffort.asFlux().subscribe { late.add(it) })

    bestEffort.publish(2)

    Assertions.assertEquals(listOf(2), late)
    Assertions.assertEquals(emptyList<String>(), warnings())
  }
}
