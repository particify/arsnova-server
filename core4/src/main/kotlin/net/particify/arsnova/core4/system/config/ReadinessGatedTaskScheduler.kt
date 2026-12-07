/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.config

import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ScheduledFuture
import org.slf4j.LoggerFactory
import org.springframework.boot.availability.ApplicationAvailability
import org.springframework.boot.availability.ReadinessState
import org.springframework.scheduling.SchedulingAwareRunnable
import org.springframework.scheduling.TaskScheduler
import org.springframework.scheduling.Trigger

/**
 * Skips every run of a task while the application does not accept traffic, so no scheduled task
 * runs before startup has finished or during shutdown. Each task is wrapped as passed in, below the
 * delegate's own rescheduling, so a skipped run of a trigger-based task does not end its schedule.
 */
class ReadinessGatedTaskScheduler(
    private val delegate: TaskScheduler,
    private val availability: ApplicationAvailability,
) : TaskScheduler {
  companion object {
    private val logger = LoggerFactory.getLogger(ReadinessGatedTaskScheduler::class.java)
  }

  override fun getClock(): Clock = delegate.clock

  override fun schedule(task: Runnable, trigger: Trigger): ScheduledFuture<*>? =
      delegate.schedule(gate(task), trigger)

  override fun schedule(task: Runnable, startTime: Instant): ScheduledFuture<*> =
      delegate.schedule(gate(task), startTime)

  override fun scheduleAtFixedRate(
      task: Runnable,
      startTime: Instant,
      period: Duration
  ): ScheduledFuture<*> = delegate.scheduleAtFixedRate(gate(task), startTime, period)

  override fun scheduleAtFixedRate(task: Runnable, period: Duration): ScheduledFuture<*> =
      delegate.scheduleAtFixedRate(gate(task), period)

  override fun scheduleWithFixedDelay(
      task: Runnable,
      startTime: Instant,
      delay: Duration
  ): ScheduledFuture<*> = delegate.scheduleWithFixedDelay(gate(task), startTime, delay)

  override fun scheduleWithFixedDelay(task: Runnable, delay: Duration): ScheduledFuture<*> =
      delegate.scheduleWithFixedDelay(gate(task), delay)

  private fun gate(task: Runnable): Runnable = GatedTask(task)

  // Forwards the qualifier, which the delegate uses to pick the scheduler bean of a task.
  private inner class GatedTask(private val task: Runnable) : SchedulingAwareRunnable {
    override fun run() {
      val readinessState = availability.readinessState
      if (readinessState == ReadinessState.ACCEPTING_TRAFFIC) {
        task.run()
      } else {
        logger.debug("Skipped scheduled task {}: readiness is {}.", task, readinessState)
      }
    }

    override fun isLongLived(): Boolean = (task as? SchedulingAwareRunnable)?.isLongLived ?: false

    override fun getQualifier(): String? = (task as? SchedulingAwareRunnable)?.qualifier

    override fun toString(): String = task.toString()
  }
}
