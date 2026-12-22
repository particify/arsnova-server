package net.particify.arsnova.websocket.adapter

import net.particify.arsnova.websocket.config.SubscriptionLimit
import org.slf4j.LoggerFactory
import org.springframework.context.event.EventListener
import org.springframework.messaging.Message
import org.springframework.messaging.MessageChannel
import org.springframework.messaging.simp.stomp.StompCommand
import org.springframework.messaging.simp.stomp.StompHeaderAccessor
import org.springframework.messaging.support.ChannelInterceptor
import org.springframework.messaging.support.MessageHeaderAccessor
import org.springframework.web.socket.messaging.SessionDisconnectEvent
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Bounds the subscriptions a single STOMP session may hold. A SUBSCRIBE over a limit is dropped
 * instead of closing the session, so a client leaking subscriptions keeps its earlier ones.
 * Leaking clients send such SUBSCRIBEs in bursts, so drops are logged at most once per interval.
 */
class SubscriptionLimitChannelInterceptor(
  private val limit: SubscriptionLimit,
  private val clock: Clock = Clock.systemUTC(),
) : ChannelInterceptor {
  companion object {
    private val DROP_LOG_INTERVAL = Duration.ofMinutes(1)
  }

  private val logger = LoggerFactory.getLogger(SubscriptionLimitChannelInterceptor::class.java)
  private val lastLoggedDrop = AtomicReference<Instant?>()
  private val suppressedDrops = AtomicLong()

  // Session id -> (subscription id -> destination). The inner maps are only accessed inside
  // compute* calls, which are atomic per session.
  private val subscriptionsBySession = ConcurrentHashMap<String, MutableMap<String, String>>()

  override fun preSend(
    message: Message<*>,
    channel: MessageChannel,
  ): Message<*>? {
    val accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor::class.java) ?: return message
    val sessionId = accessor.sessionId ?: return message
    val accepted =
      when (accessor.command) {
        StompCommand.SUBSCRIBE -> subscribe(sessionId, accessor.subscriptionId, accessor.destination)
        StompCommand.UNSUBSCRIBE -> unsubscribe(sessionId, accessor.subscriptionId)
        StompCommand.DISCONNECT -> removeSession(sessionId)
        else -> true
      }
    return if (accepted) message else null
  }

  @EventListener
  fun handleSessionDisconnect(event: SessionDisconnectEvent) {
    removeSession(event.sessionId)
  }

  private fun subscribe(
    sessionId: String,
    subscriptionId: String?,
    destination: String?,
  ): Boolean {
    if (subscriptionId == null || destination == null) {
      logger.debug("Dropping SUBSCRIBE without id or destination, session: {}", sessionId)
      return false
    }
    var rejection: String? = null
    subscriptionsBySession.compute(sessionId) { _, subscriptions ->
      val current = subscriptions ?: HashMap()
      rejection = findRejection(current, subscriptionId, destination)
      if (rejection == null) {
        current[subscriptionId] = destination
      }
      current.ifEmpty { null }
    }
    rejection?.let { logDrop(destination, it, sessionId) }
    return rejection == null
  }

  private fun logDrop(
    destination: String,
    reason: String,
    sessionId: String,
  ) {
    val now = clock.instant()
    val last = lastLoggedDrop.get()
    if ((last != null && now.isBefore(last + DROP_LOG_INTERVAL)) || !lastLoggedDrop.compareAndSet(last, now)) {
      suppressedDrops.incrementAndGet()
      return
    }
    val suppressed = suppressedDrops.getAndSet(0)
    if (suppressed == 0L) {
      logger.info("Dropping SUBSCRIBE to {} ({}), session: {}", destination, reason, sessionId)
    } else {
      logger.info(
        "Dropping SUBSCRIBE to {} ({}), session: {}; {} more drops suppressed since the last message",
        destination,
        reason,
        sessionId,
        suppressed,
      )
    }
  }

  private fun findRejection(
    subscriptions: Map<String, String>,
    subscriptionId: String,
    destination: String,
  ): String? =
    when {
      subscriptionId in subscriptions -> "duplicate subscription id"
      subscriptions.size >= limit.perSession -> "session limit of ${limit.perSession} reached"
      subscriptions.values.count { it == destination } >= limit.perDestination ->
        "destination limit of ${limit.perDestination} reached"
      else -> null
    }

  private fun unsubscribe(
    sessionId: String,
    subscriptionId: String?,
  ): Boolean {
    var removed = false
    subscriptionsBySession.computeIfPresent(sessionId) { _, subscriptions ->
      removed = subscriptionId != null && subscriptions.remove(subscriptionId) != null
      subscriptions.ifEmpty { null }
    }
    if (!removed) {
      logger.debug("Dropping UNSUBSCRIBE for unknown subscription id {}, session: {}", subscriptionId, sessionId)
    }
    return removed
  }

  private fun removeSession(sessionId: String): Boolean {
    subscriptionsBySession.remove(sessionId)
    return true
  }
}
