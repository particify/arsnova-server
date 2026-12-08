/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.config

import java.time.Duration
import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Delayed
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.boot.availability.ApplicationAvailabilityBean
import org.springframework.boot.availability.AvailabilityChangeEvent
import org.springframework.boot.availability.ReadinessState
import org.springframework.scheduling.SchedulingAwareRunnable
import org.springframework.scheduling.TaskScheduler
import org.springframework.scheduling.Trigger
import org.springframework.scheduling.TriggerContext
import org.springframework.scheduling.concurrent.ThreadPoolTaskScheduler
import org.springframework.scheduling.support.PeriodicTrigger

private const val TIMEOUT_SECONDS = 5L

class ReadinessGatedTaskSchedulerTests {
  private val availability = ApplicationAvailabilityBean()

  @Test
  fun shouldSkipRunsUntilAcceptingTraffic() {
    val recorder = RecordingTaskScheduler()
    val runs = AtomicInteger()
    ReadinessGatedTaskScheduler(recorder, availability)
        .scheduleAtFixedRate({ runs.incrementAndGet() }, Duration.ofMinutes(1))

    recorder.tasks.single().run()
    Assertions.assertEquals(0, runs.get())

    setReadiness(ReadinessState.ACCEPTING_TRAFFIC)
    recorder.tasks.single().run()
    Assertions.assertEquals(1, runs.get())
  }

  @Test
  fun shouldSkipRunsWhenRefusingTrafficAgain() {
    val recorder = RecordingTaskScheduler()
    val runs = AtomicInteger()
    setReadiness(ReadinessState.ACCEPTING_TRAFFIC)
    ReadinessGatedTaskScheduler(recorder, availability)
        .schedule({ runs.incrementAndGet() }, Instant.now())

    setReadiness(ReadinessState.REFUSING_TRAFFIC)
    recorder.tasks.single().run()
    Assertions.assertEquals(0, runs.get())
  }

  @Test
  fun shouldKeepQualifier() {
    val recorder = RecordingTaskScheduler()
    val task =
        object : SchedulingAwareRunnable {
          override fun run() = Unit

          override fun getQualifier() = "qualifier"
        }
    ReadinessGatedTaskScheduler(recorder, availability)
        .scheduleWithFixedDelay(task, Duration.ofMinutes(1))

    Assertions.assertEquals(
        "qualifier", (recorder.tasks.single() as SchedulingAwareRunnable).qualifier)
  }

  @Test
  fun shouldKeepRescheduledTriggerTasksAcrossSkippedRuns() {
    val scheduler = ThreadPoolTaskScheduler()
    scheduler.initialize()
    try {
      val triggered = CountDownLatch(2)
      val ran = CountDownLatch(1)
      val trigger = CountingTrigger(PeriodicTrigger(Duration.ofMillis(1)), triggered)
      ReadinessGatedTaskScheduler(scheduler, availability).schedule({ ran.countDown() }, trigger)

      // A second trigger evaluation means at least one run was skipped and rescheduled.
      Assertions.assertTrue(triggered.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
      Assertions.assertEquals(1, ran.count)

      setReadiness(ReadinessState.ACCEPTING_TRAFFIC)
      Assertions.assertTrue(ran.await(TIMEOUT_SECONDS, TimeUnit.SECONDS))
    } finally {
      scheduler.destroy()
    }
  }

  private fun setReadiness(state: ReadinessState) {
    availability.onApplicationEvent(AvailabilityChangeEvent(this, state))
  }

  private class CountingTrigger(private val trigger: Trigger, private val latch: CountDownLatch) :
      Trigger {
    override fun nextExecution(triggerContext: TriggerContext): Instant? {
      latch.countDown()
      return trigger.nextExecution(triggerContext)
    }
  }

  private class RecordingTaskScheduler : TaskScheduler {
    val tasks = mutableListOf<Runnable>()

    override fun schedule(task: Runnable, trigger: Trigger) = record(task)

    override fun schedule(task: Runnable, startTime: Instant) = record(task)

    override fun scheduleAtFixedRate(task: Runnable, startTime: Instant, period: Duration) =
        record(task)

    override fun scheduleAtFixedRate(task: Runnable, period: Duration) = record(task)

    override fun scheduleWithFixedDelay(task: Runnable, startTime: Instant, delay: Duration) =
        record(task)

    override fun scheduleWithFixedDelay(task: Runnable, delay: Duration) = record(task)

    private fun record(task: Runnable): ScheduledFuture<*> {
      tasks.add(task)
      return PendingFuture
    }
  }

  private object PendingFuture : ScheduledFuture<Unit> {
    override fun getDelay(unit: TimeUnit) = Long.MAX_VALUE

    override fun compareTo(other: Delayed) = 0

    override fun cancel(mayInterruptIfRunning: Boolean) = false

    override fun isCancelled() = false

    override fun isDone() = false

    override fun get() = throw UnsupportedOperationException()

    override fun get(timeout: Long, unit: TimeUnit) = throw UnsupportedOperationException()
  }
}
