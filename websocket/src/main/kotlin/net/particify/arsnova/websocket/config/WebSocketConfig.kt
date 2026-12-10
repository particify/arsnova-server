package net.particify.arsnova.websocket.config

import net.particify.arsnova.websocket.adapter.AuthChannelInterceptorAdapter
import net.particify.arsnova.websocket.adapter.SubscriptionLimitChannelInterceptor
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.context.properties.EnableConfigurationProperties
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.messaging.simp.config.ChannelRegistration
import org.springframework.messaging.simp.config.MessageBrokerRegistry
import org.springframework.scheduling.annotation.EnableScheduling
import org.springframework.web.socket.config.WebSocketMessageBrokerStats
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker
import org.springframework.web.socket.config.annotation.StompEndpointRegistry
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer

@Configuration
@EnableConfigurationProperties(WebSocketProperties::class)
@EnableScheduling
@EnableWebSocketMessageBroker
class WebSocketConfig(
  private val webSocketProperties: WebSocketProperties,
  private val authChannelInterceptorAdapter: AuthChannelInterceptorAdapter,
) : WebSocketMessageBrokerConfigurer {
  private val logger = LoggerFactory.getLogger(javaClass)

  override fun configureMessageBroker(config: MessageBrokerRegistry) {
    config
      .setApplicationDestinationPrefixes(webSocketProperties.messagingPrefix)
      .enableStompBrokerRelay(*webSocketProperties.stomp.destinationPrefix)
      .setRelayHost(webSocketProperties.stomp.relay.host)
      .setRelayPort(webSocketProperties.stomp.relay.port)
      .setClientLogin(webSocketProperties.stomp.relay.user)
      .setClientPasscode(webSocketProperties.stomp.relay.password)
      .setVirtualHost(webSocketProperties.rabbitmq.virtualHost)
  }

  override fun registerStompEndpoints(registry: StompEndpointRegistry) {
    registry.addEndpoint("/ws").withSockJS()
  }

  override fun configureClientInboundChannel(registration: ChannelRegistration) {
    // Order matters: only SUBSCRIBEs accepted by the authentication interceptor may count.
    registration.interceptors(authChannelInterceptorAdapter, subscriptionLimitChannelInterceptor())
  }

  @Bean
  fun subscriptionLimitChannelInterceptor() = SubscriptionLimitChannelInterceptor(webSocketProperties.stomp.subscriptionLimit)

  @Autowired
  fun disableWebSocketStatsLogging(webSocketMessageBrokerStats: WebSocketMessageBrokerStats) {
    webSocketMessageBrokerStats.loggingPeriod = 0
  }
}
