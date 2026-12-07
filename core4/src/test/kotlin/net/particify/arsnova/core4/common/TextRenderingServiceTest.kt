/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.common

import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.net.URI
import java.util.concurrent.atomic.AtomicInteger
import net.particify.arsnova.core4.common.TextRenderingService.TextRenderingOptions
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test
import org.springframework.aop.framework.ProxyFactory
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder
import org.springframework.boot.http.client.HttpClientSettings
import org.springframework.cache.annotation.AnnotationCacheOperationSource
import org.springframework.cache.concurrent.ConcurrentMapCacheManager
import org.springframework.cache.interceptor.CacheInterceptor
import org.springframework.web.client.RestClientException

/**
 * Builds the caching proxy by hand rather than through a Spring test context, which Spring
 * Modulith's AOT processing cannot handle without the application's own context.
 */
class TextRenderingServiceTest {
  private val requests = AtomicInteger()
  private val responses = ArrayDeque<Pair<Int, String>>()
  private val server =
      HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply {
        createContext("/render") { exchange ->
          requests.incrementAndGet()
          exchange.requestBody.readAllBytes()
          val (status, body) = synchronized(responses) { responses.removeFirst() }
          val bytes = body.toByteArray()
          exchange.responseHeaders.add("Content-Type", "application/json")
          exchange.sendResponseHeaders(status, bytes.size.toLong())
          exchange.responseBody.use { it.write(bytes) }
        }
        start()
      }
  private val service = createService()

  private fun createService(): TextRenderingService {
    val serviceUrl = URI("http://127.0.0.1:${server.address.port}")
    val target =
        TextRenderingService(
            TextRenderingProperties(true, serviceUrl),
            ClientHttpRequestFactoryBuilder.detect(),
            HttpClientSettings.defaults())
    val interceptor =
        CacheInterceptor().apply {
          setCacheOperationSource(AnnotationCacheOperationSource())
          setCacheManager(ConcurrentMapCacheManager(RENDERED_TEXTS_CACHE))
          afterPropertiesSet()
          afterSingletonsInstantiated()
        }
    val proxyFactory =
        ProxyFactory(target).apply {
          isProxyTargetClass = true
          addAdvice(interceptor)
        }
    return proxyFactory.proxy as TextRenderingService
  }

  private fun respond(status: Int, body: String) {
    synchronized(responses) { responses.addLast(status to body) }
  }

  private fun respondRendered(html: String) = respond(200, """{"html":"$html"}""")

  @AfterEach
  fun stopServer() {
    server.stop(0)
  }

  @Test
  fun shouldRenderTheSameTextOnlyOnce() {
    respondRendered("<p>text</p>")
    Assertions.assertEquals("<p>text</p>", service.renderText("text"))
    Assertions.assertEquals("<p>text</p>", service.renderText("text"))
    Assertions.assertEquals(1, requests.get())
  }

  @Test
  fun shouldRenderTheSameTextWithOtherOptionsAgain() {
    respondRendered("<p>simple</p>")
    respondRendered("<p>extended</p>")
    Assertions.assertEquals("<p>simple</p>", service.renderText("text"))
    Assertions.assertEquals(
        "<p>extended</p>", service.renderText("text", TextRenderingOptions.EXTENDED_MARKDOWN))
    Assertions.assertEquals(2, requests.get())
  }

  @Test
  fun shouldNotCacheAFailedRendering() {
    respond(500, "{}")
    respondRendered("<p>text</p>")
    Assertions.assertThrows(RestClientException::class.java) { service.renderText("text") }
    Assertions.assertEquals("<p>text</p>", service.renderText("text"))
    Assertions.assertEquals(2, requests.get())
  }

  @Test
  fun shouldNotRequestABlankText() {
    Assertions.assertNull(service.renderText(" "))
    Assertions.assertNull(service.renderText(null))
    Assertions.assertEquals(0, requests.get())
  }
}
