/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.questionnaire

import graphql.ExecutionResult
import jakarta.persistence.EntityManagerFactory
import java.time.Duration
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.reflect.KClass
import net.particify.arsnova.core4.room.Membership
import net.particify.arsnova.core4.room.Room
import net.particify.arsnova.core4.room.RoomRole
import net.particify.arsnova.core4.room.internal.MembershipServiceImpl
import net.particify.arsnova.core4.user.User
import net.particify.arsnova.core4.user.authenticationOf
import org.hibernate.SessionFactory
import org.hibernate.stat.Statistics
import org.junit.jupiter.api.Assertions
import org.reactivestreams.Publisher
import org.springframework.graphql.ExecutionGraphQlService
import org.springframework.security.core.context.SecurityContextHolder
import reactor.core.Disposable
import reactor.core.publisher.Flux

/**
 * Samples the shared computations often, so that the statement tests do not wait for seconds until
 * one is over. Every statement test sets the same value, so that they share one application
 * context.
 */
const val SHORT_SAMPLE_INTERVAL_PROPERTY = "questionnaire.subscriptions.sample-interval=100ms"

private val DELIVERY_TIMEOUT = Duration.ofSeconds(10)
private val POLL_INTERVAL = Duration.ofMillis(50)

/** Longer than a few of the short sample intervals, so that no recomputation is still to come. */
private val QUIET_PERIOD = Duration.ofMillis(400)

/**
 * Subscribers of one subscription document, counting the emissions each of them received, for tests
 * showing that the statements an update takes do not grow with the number of subscribers.
 */
class CountingSubscribers(
    private val graphQlService: ExecutionGraphQlService,
    document: String,
    count: Int
) : AutoCloseable {
  private val emissions = List(count) { AtomicInteger() }
  private val subscriptions: List<Disposable> = emissions.map { subscribe(document, it) }

  private fun subscribe(document: String, received: AtomicInteger): Disposable {
    val response = graphQlService.executeAsCurrentUser(document)
    Assertions.assertTrue(response.errors.isEmpty(), response.errors.toString())
    return Flux.from(response.getData<Publisher<ExecutionResult>>()!!).subscribe {
      Assertions.assertTrue(it.errors.isEmpty(), it.errors.toString())
      received.incrementAndGet()
    }
  }

  /** Waits until every subscriber received [expected] emissions since subscribing or [reset]. */
  fun await(expected: Int) {
    val deadline = System.nanoTime() + DELIVERY_TIMEOUT.toNanos()
    while (emissions.any { it.get() < expected }) {
      Assertions.assertTrue(
          System.nanoTime() < deadline,
          "Not every subscriber got $expected: ${emissions.map { it.get() }}")
      Thread.sleep(POLL_INTERVAL)
    }
  }

  /** Starts counting the emissions anew, for those of an update to be told from earlier ones. */
  fun reset() {
    emissions.forEach { it.set(0) }
  }

  override fun close() {
    subscriptions.forEach(Disposable::dispose)
  }
}

/** Counts the statements Hibernate prepares between [clear] and [count]. */
class StatementCounter(entityManagerFactory: EntityManagerFactory) : AutoCloseable {
  val statistics: Statistics =
      entityManagerFactory.unwrap(SessionFactory::class.java).statistics.also {
        it.isStatisticsEnabled = true
      }

  fun clear() = statistics.clear()

  fun count(): Long = statistics.prepareStatementCount

  /** Waits until no statement has been prepared for a while, so that all computations are over. */
  fun awaitQuiet() {
    val deadline = System.nanoTime() + DELIVERY_TIMEOUT.toNanos()
    var last = count()
    do {
      Assertions.assertTrue(System.nanoTime() < deadline, "Statements kept coming: ${count()}")
      Thread.sleep(QUIET_PERIOD)
      val previous = last
      last = count()
    } while (last != previous)
  }

  /** How often the queries whose text contains [fragment] were executed. */
  fun executionsOf(fragment: String): Long =
      statistics.queries
          .filter { it.contains(fragment) }
          .sumOf { statistics.getQueryStatistics(it).executionCount }

  /** How often instances of [entity] were loaded from the database. */
  fun loadsOf(entity: KClass<*>): Long = statistics.getEntityStatistics(entity.java.name).loadCount

  override fun close() {
    statistics.isStatisticsEnabled = false
  }
}

/**
 * What an update took: every statement prepared, and how often the read all subscribers share was
 * executed.
 */
data class UpdateStatements(val total: Long, val sharedReads: Long)

/**
 * Measures the statements an update takes to reach the subscribers of a subscription, for tests
 * showing that they do not grow with the number of subscribers.
 */
class UpdateStatementProbe(
    private val graphQlService: ExecutionGraphQlService,
    private val entityManagerFactory: EntityManagerFactory
) {
  /**
   * Subscribes each of [subscribers] to [document] and waits for the [initialEmissions] a
   * subscription starts with. Then it lets a first [update] reach every subscriber and every
   * computation it caused end, and counts the statements of a second [update] until every
   * subscriber received it. [sharedReads] tells the executions of the shared read from the
   * statistics.
   */
  fun measure(
      subscribers: List<User>,
      document: String,
      initialEmissions: Int = 0,
      sharedReads: (StatementCounter) -> Long,
      update: () -> Unit
  ): UpdateStatements {
    val subscriptions =
        subscribers.map { asUser(it) { CountingSubscribers(graphQlService, document, 1) } }
    try {
      StatementCounter(entityManagerFactory).use { counter ->
        subscriptions.forEach { it.await(initialEmissions) }
        update()
        subscriptions.forEach { it.await(initialEmissions + 1) }
        counter.awaitQuiet()
        subscriptions.forEach(CountingSubscribers::reset)
        counter.clear()
        update()
        subscriptions.forEach { it.await(1) }
        return UpdateStatements(counter.count(), sharedReads(counter))
      }
    } finally {
      subscriptions.forEach(CountingSubscribers::close)
    }
  }
}

/** Runs [action] authenticated as [user], restoring the authentication before. */
fun <T> asUser(user: User, action: () -> T): T {
  val context = SecurityContextHolder.getContext()
  val previous = context.authentication
  context.authentication = authenticationOf(user)
  try {
    return action()
  } finally {
    context.authentication = previous
  }
}

fun MembershipServiceImpl.join(roomId: UUID, user: User, role: RoomRole) {
  save(Membership(room = Room(id = roomId), user = User(id = user.id), role = role))
}
