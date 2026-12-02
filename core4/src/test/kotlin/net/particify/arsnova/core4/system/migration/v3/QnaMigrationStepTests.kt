/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import java.util.UUID
import net.particify.arsnova.core4.system.migration.v3.MigrationFixtures.id
import org.junit.jupiter.api.Assertions
import org.junit.jupiter.api.Test

class QnaMigrationStepTests : MigrationStepTests() {
  private fun qna(room: Int): Map<String, String?> =
      jdbcClient
          .sql(
              "SELECT id, state, auto_publish, threshold, topic, created_by FROM qna.qna WHERE room_id = :id")
          .param("id", uuid(id('a', room)))
          .query { rs, _ -> (1..6).associate { rs.metaData.getColumnName(it) to rs.getString(it) } }
          .single()

  private fun tags(room: Int): List<String> =
      jdbcClient
          .sql(
              "SELECT t.name FROM qna.tag t JOIN qna.qna q ON q.id = t.qna_id " +
                  "WHERE q.room_id = :id ORDER BY t.name")
          .param("id", uuid(id('a', room)))
          .query(String::class.java)
          .list()
          .filterNotNull()

  private fun post(body: String): Map<String, String?> =
      jdbcClient
          .sql(
              "SELECT p.id, p.correct, p.favorite, p.moderation_state, p.created_by, " +
                  "(SELECT string_agg(t.name, ',') FROM qna.post_tag_mapping m " +
                  "JOIN qna.tag t ON t.id = m.tag_id WHERE m.post_id = p.id) AS tags " +
                  "FROM qna.post p JOIN qna.qna q ON q.id = p.qna_id " +
                  "WHERE q.room_id = :roomId AND p.body = :body")
          .param("roomId", uuid(id('a', 11)))
          .param("body", body)
          .query { rs, _ -> (1..6).associate { rs.metaData.getColumnName(it) to rs.getString(it) } }
          .single()

  private fun replies(postId: String): List<String> =
      jdbcClient
          .sql("SELECT body || ' ' || created_by FROM qna.reply WHERE post_id = :id")
          .param("id", UUID.fromString(postId))
          .query(String::class.java)
          .list()
          .filterNotNull()

  private fun votes(postId: String): List<String> =
      jdbcClient
          .sql("SELECT user_id || ' ' || value FROM qna.vote WHERE post_id = :id ORDER BY user_id")
          .param("id", UUID.fromString(postId))
          .query(String::class.java)
          .list()
          .filterNotNull()

  @Test
  fun shouldCreateAQnaPerRoomFromItsV3Settings() {
    Assertions.assertEquals(
        listOf(
            listOf("STARTED", "f", "Q&A", uuid(id('b', 11)).toString()),
            listOf("PAUSED", "t"),
            listOf("STOPPED", "t"),
            listOf("STOPPED", "t")),
        listOf(
            qna(11).let { listOf(it["state"], it["auto_publish"], it["topic"], it["created_by"]) },
            qna(12).let { listOf(it["state"], it["auto_publish"]) },
            qna(13).let { listOf(it["state"], it["auto_publish"]) },
            qna(14).let { listOf(it["state"], it["auto_publish"]) }))
  }

  @Test
  fun shouldClampThresholdsAndTrimTags() {
    Assertions.assertEquals(
        listOf("-50", "-5", null), listOf(11, 12, 13).map { qna(it)["threshold"] })
    Assertions.assertEquals(listOf("Spaced", "Tag A"), tags(11))
  }

  @Test
  fun shouldMigrateAPostWithItsTagReplyAndVotes() {
    val post = post("Tagged question")
    Assertions.assertEquals(
        listOf("t", "t", "ACCEPTED", uuid(id('b', 12)).toString(), "Spaced"),
        listOf("correct", "favorite", "moderation_state", "created_by", "tags").map { post[it] })
    Assertions.assertEquals(listOf("The answer $ghostUser"), replies(post["id"]!!))
    Assertions.assertEquals(
        listOf("$ghostUser -1", "${uuid(id('b', 11))} 1").sorted(), votes(post["id"]!!))
  }

  @Test
  fun shouldGiveAPostAndVoteOfTheNilUserToTheGhostUserAndDropAnUnknownTag() {
    val post = post("Anonymous question")
    Assertions.assertEquals(
        listOf("f", "f", "REJECTED", ghostUser.toString(), null),
        listOf("correct", "favorite", "moderation_state", "created_by", "tags").map { post[it] })
    Assertions.assertEquals(listOf<String>(), replies(post["id"]!!))
    Assertions.assertEquals(listOf("$ghostUser 1"), votes(post["id"]!!))
  }
}
