/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import jakarta.persistence.EntityManager
import jakarta.persistence.PersistenceContext
import java.time.Instant
import java.util.UUID
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component

private const val ID_CHUNK_SIZE = 1000

private const val SELECT_EXISTING_IDS = """SELECT id FROM "user"."user" WHERE id IN (:ids)"""

/**
 * The rows of users already removed by the scheduled deletion of marked accounts, which is what a
 * deleted v3 account would have become in v4. Neither statistics nor sweeps nor logins see them,
 * and no deletion event fires for them.
 */
private fun insertTombstonesSql(count: Int): String =
    """INSERT INTO "user"."user" (id, enabled, deleted, deleted_at, created_at) VALUES """ +
        (0 until count).joinToString { "(:id$it, false, true, :deletedAt, :createdAt$it)" } +
        " ON CONFLICT (id) DO NOTHING RETURNING id"

/**
 * Stands in for v3 users which no longer exist but whose answers or templates are kept, with one
 * already deleted user row per missing user. Both statements are native: JPA neither sees
 * soft-deleted users, whose IDs would then collide, nor writes the deletion columns.
 *
 * The ghost user of `UserService.getOrCreateGhostUser` is the alternative where whose data it was
 * does not matter, as for room owners, announcements and Q&A posts and votes: it is one shared row
 * for all of them. Answers need a user each, as only one answer per user and round is allowed and
 * leaderboards rank by creator, so one ghost would merge the answers of different people.
 */
@Component
class TombstoneUsers(@PersistenceContext private val entityManager: EntityManager) {
  private val logger = LoggerFactory.getLogger(this::class.java)

  /** The [ids] which have a user row, soft-deleted users included. */
  fun findExisting(ids: Collection<UUID>): Set<UUID> =
      ids.distinct()
          .chunked(ID_CHUNK_SIZE)
          .flatMap {
            entityManager
                .createNativeQuery(SELECT_EXISTING_IDS, UUID::class.java)
                .setParameter("ids", it)
                .resultList
                .filterIsInstance<UUID>()
          }
          .toSet()

  /**
   * Creates a tombstone user for every ID without a user row, created at the instant it maps to.
   * Returns the number of them created.
   */
  fun createMissing(createdAtById: Map<UUID, Instant>): Int {
    if (createdAtById.isEmpty()) return 0
    val existing = findExisting(createdAtById.keys)
    val deletedAt = Instant.now()
    return createdAtById.entries
        .filter { it.key !in existing }
        .chunked(ID_CHUNK_SIZE)
        .sumOf { insertTombstones(it, deletedAt) }
  }

  private fun insertTombstones(
      createdAtById: List<Map.Entry<UUID, Instant>>,
      deletedAt: Instant
  ): Int {
    val query =
        entityManager
            .createNativeQuery(insertTombstonesSql(createdAtById.size), UUID::class.java)
            .setParameter("deletedAt", deletedAt)
    createdAtById.forEachIndexed { i, (id, createdAt) ->
      query.setParameter("id$i", id).setParameter("createdAt$i", createdAt)
    }
    val created = query.resultList.filterIsInstance<UUID>().toSet()
    createdAtById
        .filter { it.key in created }
        .forEach { logger.debug("Tombstone user {} created.", it.key) }
    return created.size
  }
}
