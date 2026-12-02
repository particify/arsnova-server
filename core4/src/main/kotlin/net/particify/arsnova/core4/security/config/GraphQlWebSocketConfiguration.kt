/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.security.config

import jakarta.websocket.Session
import net.particify.arsnova.core4.security.internal.WebSocketSessionExpiry
import org.apache.tomcat.websocket.Constants
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.boot.graphql.autoconfigure.GraphQlProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.graphql.server.webmvc.GraphQlWebSocketHandler
import org.springframework.web.servlet.HandlerMapping
import org.springframework.web.socket.WebSocketHandler
import org.springframework.web.socket.WebSocketSession
import org.springframework.web.socket.adapter.NativeWebSocketSession
import org.springframework.web.socket.handler.WebSocketHandlerDecorator
import org.springframework.web.socket.server.support.DefaultHandshakeHandler
import org.springframework.web.socket.server.support.WebSocketHandlerMapping
import org.springframework.web.socket.server.support.WebSocketHttpRequestHandler

/** Spring Boot's mapping for the GraphQL WebSocket endpoint has this order. */
private const val BOOT_GRAPHQL_WEBSOCKET_MAPPING_ORDER = -2

/**
 * Tomcat drops the connection without a close frame if one with a code other than 1000 is not
 * written within 50 ms by default, and the client then sees 1006 instead of the graphql-ws code. A
 * normal closure gets Tomcat's blocking send timeout of 20 s.
 */
private const val ABNORMAL_CLOSE_SEND_TIMEOUT_MILLIS = 500L

/**
 * Maps the GraphQL WebSocket endpoint ahead of Spring Boot's own mapping, with the same handler and
 * handshake interceptors, so that [WebSocketSessionExpiry] sees every session.
 */
@Configuration
@ConditionalOnProperty("spring.graphql.websocket.path")
class GraphQlWebSocketConfiguration {
  @Bean
  fun expiringGraphQlWebSocketMapping(
      handler: GraphQlWebSocketHandler,
      properties: GraphQlProperties,
      sessionExpiry: WebSocketSessionExpiry
  ): HandlerMapping {
    val requestHandler =
        WebSocketHttpRequestHandler(
            CloseSendTimeoutDecorator(sessionExpiry.decorate(handler)), DefaultHandshakeHandler())
    requestHandler.setHandshakeInterceptors(
        handler.initWebSocketHttpRequestHandler(DefaultHandshakeHandler()).handshakeInterceptors)
    val mapping = WebSocketHandlerMapping()
    mapping.setWebSocketUpgradeMatch(true)
    mapping.urlMap = mapOf(checkNotNull(properties.websocket.path) to requestHandler)
    mapping.order = BOOT_GRAPHQL_WEBSOCKET_MAPPING_ORDER - 1
    return mapping
  }
}

private class CloseSendTimeoutDecorator(delegate: WebSocketHandler) :
    WebSocketHandlerDecorator(delegate) {
  override fun afterConnectionEstablished(session: WebSocketSession) {
    (session as? NativeWebSocketSession)
        ?.getNativeSession(Session::class.java)
        ?.userProperties
        ?.set(
            Constants.ABNORMAL_SESSION_CLOSE_SEND_TIMEOUT_PROPERTY,
            ABNORMAL_CLOSE_SEND_TIMEOUT_MILLIS)
    super.afterConnectionEstablished(session)
  }
}
