package net.particify.arsnova.websocket.adapter

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.mockk.every
import io.mockk.mockk
import net.particify.arsnova.websocket.config.SubscriptionLimit
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.messaging.Message
import org.springframework.messaging.MessageChannel
import org.springframework.messaging.simp.stomp.StompCommand
import org.springframework.messaging.simp.stomp.StompHeaderAccessor
import org.springframework.messaging.support.MessageBuilder
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.messaging.SessionDisconnectEvent
import java.time.Clock
import java.time.Duration
import java.time.Instant

class SubscriptionLimitChannelInterceptorTest {
  private val channel = mockk<MessageChannel>()
  private var now = Instant.parse("2026-01-01T00:00:00Z")
  private val clock = mockk<Clock> { every { instant() } answers { now } }
  private val interceptor =
    SubscriptionLimitChannelInterceptor(SubscriptionLimit(perDestination = 2, perSession = 3), clock)
  private val logger = LoggerFactory.getLogger(SubscriptionLimitChannelInterceptor::class.java) as Logger
  private val logAppender = ListAppender<ILoggingEvent>().also { it.start() }

  init {
    logger.addAppender(logAppender)
  }

  @AfterEach
  fun detachLogAppender() {
    logger.detachAppender(logAppender)
  }

  @Test
  fun shouldDropSubscribeOverDestinationLimit() {
    assertNotNull(subscribe("1", "/topic/a"))
    assertNotNull(subscribe("2", "/topic/a"))
    assertNull(subscribe("3", "/topic/a"))
    assertNotNull(subscribe("4", "/topic/b"))
  }

  @Test
  fun shouldDropSubscribeOverSessionLimit() {
    assertNotNull(subscribe("1", "/topic/a"))
    assertNotNull(subscribe("2", "/topic/b"))
    assertNotNull(subscribe("3", "/topic/c"))
    assertNull(subscribe("4", "/topic/d"))
    assertNotNull(subscribe("5", "/topic/d", sessionId = "other"))
  }

  @Test
  fun shouldDropSubscribeWithDuplicateId() {
    assertNotNull(subscribe("1", "/topic/a"))
    assertNull(subscribe("1", "/topic/b"))
  }

  @Test
  fun shouldFreeCapacityOnUnsubscribe() {
    assertNotNull(subscribe("1", "/topic/a"))
    assertNotNull(subscribe("2", "/topic/a"))
    assertNotNull(unsubscribe("1"))
    assertNotNull(subscribe("3", "/topic/a"))
  }

  @Test
  fun shouldDropUnsubscribeOfDroppedSubscription() {
    assertNotNull(subscribe("1", "/topic/a"))
    assertNotNull(subscribe("2", "/topic/a"))
    assertNull(subscribe("3", "/topic/a"))
    assertNull(unsubscribe("3"))
    assertNull(unsubscribe("unknown", sessionId = "other"))
  }

  @Test
  fun shouldFreeCapacityOnDisconnectFrame() {
    fillSession()
    assertNotNull(send(StompHeaderAccessor.create(StompCommand.DISCONNECT), SESSION_ID))
    fillSession()
  }

  @Test
  fun shouldFreeCapacityOnSessionDisconnectEvent() {
    fillSession()
    val message = buildMessage(StompHeaderAccessor.create(StompCommand.DISCONNECT), SESSION_ID)
    interceptor.handleSessionDisconnect(SessionDisconnectEvent(this, message, SESSION_ID, CloseStatus.NO_STATUS_CODE))
    fillSession()
  }

  @Test
  fun shouldThrottleDropLogAndReportSuppressedDrops() {
    assertNotNull(subscribe("1", "/topic/a"))
    assertNotNull(subscribe("2", "/topic/a"))
    assertNull(subscribe("3", "/topic/a"))
    assertNull(subscribe("4", "/topic/a"))
    assertNull(subscribe("5", "/topic/a"))
    assertEquals(1, infoMessages().size)

    now += Duration.ofMinutes(1)
    assertNull(subscribe("6", "/topic/a"))
    val messages = infoMessages()
    assertEquals(2, messages.size)
    assertEquals(
      "Dropping SUBSCRIBE to /topic/a (destination limit of 2 reached), session: session; " +
        "2 more drops suppressed since the last message",
      messages.last(),
    )
  }

  private fun infoMessages() = logAppender.list.filter { it.level == Level.INFO }.map { it.formattedMessage }

  private fun fillSession() {
    assertNotNull(subscribe("1", "/topic/a"))
    assertNotNull(subscribe("2", "/topic/b"))
    assertNotNull(subscribe("3", "/topic/c"))
    assertNull(subscribe("4", "/topic/d"))
  }

  private fun subscribe(
    subscriptionId: String,
    destination: String,
    sessionId: String = SESSION_ID,
  ): Message<*>? {
    val accessor = StompHeaderAccessor.create(StompCommand.SUBSCRIBE)
    accessor.subscriptionId = subscriptionId
    accessor.destination = destination
    return send(accessor, sessionId)
  }

  private fun unsubscribe(
    subscriptionId: String,
    sessionId: String = SESSION_ID,
  ): Message<*>? {
    val accessor = StompHeaderAccessor.create(StompCommand.UNSUBSCRIBE)
    accessor.subscriptionId = subscriptionId
    return send(accessor, sessionId)
  }

  private fun send(
    accessor: StompHeaderAccessor,
    sessionId: String,
  ): Message<*>? = interceptor.preSend(buildMessage(accessor, sessionId), channel)

  private fun buildMessage(
    accessor: StompHeaderAccessor,
    sessionId: String,
  ): Message<ByteArray> {
    accessor.sessionId = sessionId
    accessor.setLeaveMutable(true)
    return MessageBuilder.createMessage(ByteArray(0), accessor.messageHeaders)
  }

  companion object {
    private const val SESSION_ID = "session"
  }
}
