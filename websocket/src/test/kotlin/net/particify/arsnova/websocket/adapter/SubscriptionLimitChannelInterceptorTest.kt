package net.particify.arsnova.websocket.adapter

import io.mockk.mockk
import net.particify.arsnova.websocket.config.SubscriptionLimit
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.springframework.messaging.Message
import org.springframework.messaging.MessageChannel
import org.springframework.messaging.simp.stomp.StompCommand
import org.springframework.messaging.simp.stomp.StompHeaderAccessor
import org.springframework.messaging.support.MessageBuilder
import org.springframework.web.socket.CloseStatus
import org.springframework.web.socket.messaging.SessionDisconnectEvent

class SubscriptionLimitChannelInterceptorTest {
  private val channel = mockk<MessageChannel>()
  private val interceptor = SubscriptionLimitChannelInterceptor(SubscriptionLimit(perDestination = 2, perSession = 3))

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
