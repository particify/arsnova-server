/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import jakarta.persistence.PersistenceException
import java.sql.SQLException
import org.springframework.dao.DataAccessException

object MigrationFailures {
  /**
   * Whether [e] is an error of the application in a single document, which a migration may skip,
   * rather than one of the database, which always fails the step. So that an empty HTTP response is
   * not skipped as such an error, the HTTP calls throw a
   * [org.springframework.web.client.RestClientException] for it rather than failing on `!!`.
   */
  fun isSkippable(e: Throwable): Boolean =
      (e is IllegalArgumentException || e is IllegalStateException || e is NullPointerException) &&
          generateSequence<Throwable>(e) { it.cause }
              .none {
                it is PersistenceException || it is DataAccessException || it is SQLException
              }
}
