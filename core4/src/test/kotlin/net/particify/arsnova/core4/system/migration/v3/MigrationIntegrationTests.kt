/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import jakarta.persistence.EntityManager
import java.util.UUID
import javax.sql.DataSource
import kotlin.random.Random
import net.particify.arsnova.core4.TestcontainersConfiguration
import org.springframework.amqp.rabbit.core.RabbitTemplate
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.ApplicationContext
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.DependsOn
import org.springframework.context.annotation.Import
import org.springframework.jdbc.core.simple.JdbcClient
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.DynamicPropertyRegistrar
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.springframework.transaction.PlatformTransactionManager
import org.springframework.transaction.support.TransactionTemplate

private const val SHORT_ID_BOUND = 100_000_000

/**
 * The dev fixtures, which the test database holds, include series and a template. The migration
 * skips its template and series steps while their tables have rows, so those are removed.
 */
private val REMOVE_QUESTIONNAIRE_FIXTURES =
    listOf(
        "DELETE FROM questionnaire.template_tag_mapping",
        "DELETE FROM questionnaire.template",
        "UPDATE questionnaire.questionnaire " +
            "SET active_round_id = NULL, published_up_to_content_id = NULL",
        "UPDATE questionnaire.content SET active_round_id = NULL",
        "DELETE FROM questionnaire.answer",
        "DELETE FROM questionnaire.round",
        "DELETE FROM questionnaire.content",
        "DELETE FROM questionnaire.questionnaire",
    )

/** Rooms publish events, which none of the behaviour covered here depends on. */
private const val EXTERNALIZATION_PROPERTY = "spring.modulith.events.externalization.enabled=false"

/**
 * A bean rather than a static field, so that the context stops the stub: its server thread would
 * otherwise keep the AOT processor's JVM alive.
 */
@TestConfiguration(proxyBeanMethods = false)
class CouchdbStubConfiguration {
  @Bean fun couchdbStub() = CouchdbStub()

  @Bean
  fun couchdbStubProperties(couchdbStub: CouchdbStub) = DynamicPropertyRegistrar {
    it.add("persistence.v3-migration.couchdb.url") { couchdbStub.url }
    it.add("persistence.v3-migration.room-access-url") { couchdbStub.roomAccessUrl }
  }

  @Bean
  @DependsOn("liquibase")
  fun questionnaireFixturesRemoved(dataSource: DataSource): QuestionnaireFixturesRemoved {
    val jdbcClient = JdbcClient.create(dataSource)
    REMOVE_QUESTIONNAIRE_FIXTURES.forEach { jdbcClient.sql(it).update() }
    return QuestionnaireFixturesRemoved()
  }

  class QuestionnaireFixturesRemoved
}

/**
 * Runs migration steps against the test database, with CouchDB stood in for by [CouchdbStub]. The
 * migrators are created through the bean factory rather than injected, because enabling the
 * migration would run all of it at startup. All subclasses share one application context and
 * therefore one database. A step is skipped once its table has rows, so whichever subclass runs a
 * step first migrates the fixtures for all of them, and the tests do not depend on their order.
 */
@SpringBootTest(properties = [EXTERNALIZATION_PROPERTY])
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, CouchdbStubConfiguration::class)
abstract class MigrationIntegrationTests {
  @Autowired lateinit var applicationContext: ApplicationContext
  @Autowired lateinit var entityManager: EntityManager
  @Autowired lateinit var dataSource: DataSource
  @Autowired lateinit var transactionManager: PlatformTransactionManager
  @Autowired lateinit var couchdbMigrator: CouchdbMigrator
  @Autowired lateinit var tombstoneUsers: TombstoneUsers

  /** Updating a migrated room sends an event to RabbitMQ directly, bypassing externalization. */
  @MockitoBean lateinit var rabbitTemplate: RabbitTemplate

  protected val jdbcClient: JdbcClient by lazy { JdbcClient.create(dataSource) }

  companion object {
    fun uuid(prefix: Char, number: Int): UUID =
        UuidHelper.stringToUuid(MigrationFixtures.id(prefix, number))!!
  }

  /** A migrator with its dependencies injected and its transactions applied. */
  protected final inline fun <reified T : Any> createBean(): T =
      applicationContext.autowireCapableBeanFactory.createBean(T::class.java)

  protected fun <T : Any> inTransaction(fn: () -> T): T =
      TransactionTemplate(transactionManager).execute { fn() }

  protected fun createUser(id: UUID) {
    jdbcClient
        .sql("""INSERT INTO "user"."user" (id) VALUES (:id) ON CONFLICT DO NOTHING""")
        .param("id", id)
        .update()
  }

  protected fun createRoom(id: UUID, ownerId: UUID) {
    jdbcClient
        .sql(
            "INSERT INTO room.room (id, short_id, name, created_by) " +
                "VALUES (:id, :shortId, 'Migration test', :ownerId) ON CONFLICT DO NOTHING")
        .param("id", id)
        .param("shortId", Random.nextInt(SHORT_ID_BOUND))
        .param("ownerId", ownerId)
        .update()
  }
}
