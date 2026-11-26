/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

/** A v3 document which does not fit the model it is converted to. */
class InvalidDocumentException(design: String, id: String, cause: Throwable) :
    IllegalArgumentException("$design document $id is invalid: ${cause.message}", cause)
