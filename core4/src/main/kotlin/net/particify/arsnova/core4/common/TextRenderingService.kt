/* Copyright 2025-2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.common

import com.fasterxml.jackson.annotation.JsonProperty
import org.slf4j.Logger
import org.slf4j.LoggerFactory
import org.springframework.boot.http.client.ClientHttpRequestFactoryBuilder
import org.springframework.boot.http.client.HttpClientSettings
import org.springframework.cache.annotation.Cacheable
import org.springframework.http.MediaType
import org.springframework.stereotype.Service
import org.springframework.web.client.RestClient

const val RENDERED_TEXTS_CACHE = "rendered-texts"

/**
 * Renders texts through the formatting service. The rendering of a text depends on nothing but the
 * text and the options, so it is cached by those, and a failed rendering is not cached.
 */
@Service
class TextRenderingService(
    properties: TextRenderingProperties,
    requestFactoryBuilder: ClientHttpRequestFactoryBuilder<*>,
    httpClientSettings: HttpClientSettings
) {
  companion object {
    val logger: Logger = LoggerFactory.getLogger(this::class.java)
  }

  private val client =
      RestClient.builder()
          .requestFactory(requestFactoryBuilder.build(httpClientSettings))
          .baseUrl(properties.serviceUrl)
          .defaultHeaders {
            it.accept = listOf(MediaType.APPLICATION_JSON)
            it.contentType = MediaType.APPLICATION_JSON
          }
          .build()

  @Cacheable(RENDERED_TEXTS_CACHE, unless = "#result == null")
  fun renderText(
      unrenderedText: String?,
      textRenderingOptions: TextRenderingOptions = TextRenderingOptions()
  ): String? {
    if (unrenderedText.isNullOrBlank()) {
      return null
    }

    val requestEntity = RenderingRequestEntity(unrenderedText, textRenderingOptions)
    logger.trace("Sending text to rendering service: {}", unrenderedText.hashCode())
    val responseEntity: RenderingResponseEntity? =
        client
            .post()
            .uri("/render")
            .body(requestEntity)
            .retrieve()
            .body(RenderingResponseEntity::class.java)
    return responseEntity?.html
  }

  private data class RenderingRequestEntity(val text: String, val options: TextRenderingOptions)

  private data class RenderingResponseEntity(var html: String)

  data class TextRenderingOptions(
      @field:JsonProperty("linebreaks") val linebreaksEnabled: Boolean = true,
      @field:JsonProperty("markdown") val markdownEnabled: Boolean = true,
      @field:JsonProperty("latex") val latexEnabled: Boolean = true,
      @field:JsonProperty val markdownFeatureset: MarkdownFeatureset? = MarkdownFeatureset.SIMPLE
  ) {
    companion object {
      /** For texts authored as documents, such as content bodies, rather than as short labels. */
      val EXTENDED_MARKDOWN = TextRenderingOptions(markdownFeatureset = MarkdownFeatureset.EXTENDED)
    }

    enum class MarkdownFeatureset {
      MINIMUM,
      SIMPLE,
      EXTENDED
    }
  }
}
