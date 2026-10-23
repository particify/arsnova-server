/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import tools.jackson.databind.DeserializationFeature
import tools.jackson.databind.json.JsonMapper
import tools.jackson.module.kotlin.jacksonMapperBuilder
import tools.jackson.module.kotlin.readValue

private const val ID_DIGITS = 31

/**
 * CouchDB documents of every v3 type the migration reads, stored the way v3 persists them. Each
 * file is named after the design document of its type.
 */
object MigrationFixtures {
  val objectMapper: JsonMapper =
      jacksonMapperBuilder().disable(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES).build()

  fun jsonOrNull(design: String): String? =
      javaClass.getResource("/migration/v3/$design.json")?.readText()

  fun json(design: String): String = checkNotNull(jsonOrNull(design))

  inline fun <reified T : Entity> load(): List<T> = loadDesign(T::class.simpleName!!)

  /** Documents of another design which have the shape of [T]. */
  inline fun <reified T : Entity> loadDesign(design: String): List<T> =
      objectMapper.readValue(json(design))

  inline fun <reified T : Entity> load(id: String): T = load<T>().single { it.id == id }

  fun id(prefix: Char, number: Int): String = "$prefix${number.toString().padStart(ID_DIGITS, '0')}"
}
