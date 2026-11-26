/* Copyright 2026 Particify GmbH
 * SPDX-License-Identifier: MIT
 */
package net.particify.arsnova.core4.system.migration.v3

import java.time.OffsetDateTime
import java.util.UUID
import javax.sql.DataSource
import org.junit.jupiter.api.BeforeAll
import org.junit.jupiter.api.TestInstance
import org.springframework.beans.factory.aspectj.AnnotationBeanConfigurerAspect
import org.springframework.boot.jpa.autoconfigure.EntityManagerFactoryDependsOnPostProcessor
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.DependsOn
import org.springframework.context.annotation.Import
import org.springframework.core.io.ClassPathResource
import org.springframework.jdbc.datasource.init.ScriptUtils
import org.springframework.test.context.DynamicPropertyRegistrar
import org.springframework.test.context.TestPropertySource
import org.springframework.test.context.aot.DisabledInAotMode
import org.springframework.test.context.bean.override.mockito.MockitoBean
import org.testcontainers.postgresql.PostgreSQLContainer

/**
 * The database of the v3 Q&A service, as a schema of the test database, created once per
 * application context from `migration/v3/legacy-qna.sql`.
 */
@TestConfiguration(proxyBeanMethods = false)
class LegacyQnaDatabaseConfiguration {
  @Bean
  fun legacyQnaDatabaseProperties(container: PostgreSQLContainer) = DynamicPropertyRegistrar {
    val separator = if (container.jdbcUrl.contains("?")) "&" else "?"
    it.add("persistence.v3-migration.qna.datasource.url") {
      container.jdbcUrl + separator + "currentSchema=legacy_qna"
    }
    it.add("persistence.v3-migration.qna.datasource.username") { container.username }
    it.add("persistence.v3-migration.qna.datasource.password") { container.password }
  }

  @Bean
  @DependsOn("liquibase")
  fun legacyQnaSchema(dataSource: DataSource): LegacyQnaSchema {
    dataSource.connection.use {
      ScriptUtils.executeSqlScript(it, ClassPathResource("migration/v3/legacy-qna.sql"))
    }
    return LegacyQnaSchema()
  }

  class LegacyQnaSchema
}

/**
 * Spring Data's AuditingEntityListener is woven for @Configurable: a JVM-wide aspect injects the
 * auditing handler of the context that bound the aspect last. Without auditing, this context does
 * not bind it, so its listener would get the handler of an earlier cached test context.
 */
@TestConfiguration(proxyBeanMethods = false)
class BeanConfigurerAspectConfiguration {
  @Bean
  fun beanConfigurerAspect(): AnnotationBeanConfigurerAspect =
      AnnotationBeanConfigurerAspect.aspectOf()

  companion object {
    @Bean
    @JvmStatic
    fun entityManagerFactoryDependsOnBeanConfigurerAspect() =
        EntityManagerFactoryDependsOnPostProcessor("beanConfigurerAspect")
  }
}

/**
 * Runs the steps which read users, rooms with their memberships, announcements, the Q&A and
 * violation reports, on a database without the dev fixtures, as each of those steps only runs on
 * empty tables. All subclasses share one application context, and so one database: whichever runs
 * first migrates the fixtures for all of them, and the steps skip themselves for the others.
 *
 * The migration is enabled, as in production, because that disables JPA auditing, which would
 * otherwise overwrite the timestamps carried over from v3. Its executor is replaced, so that it
 * does not run everything at startup; the migration cannot run with AOT-generated artifacts.
 */
@TestPropertySource(
    properties =
        [
            "persistence.v3-migration.enabled=true",
            "spring.liquibase.contexts=default",
            "persistence.v3-migration.authentication-provider-mapping.CAS=6e3d1f4b-0c2a-4a8e-9d7f-3b5c1e2a4f60",
            "persistence.v3-migration.authentication-provider-mapping.LDAP=2c62a4a8-9a1a-4e0e-9c4b-2f7fd2e0f0f5",
        ])
@Import(LegacyQnaDatabaseConfiguration::class, BeanConfigurerAspectConfiguration::class)
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
@DisabledInAotMode("The v3 migration cannot run with AOT-generated artifacts.")
abstract class MigrationStepTests : MigrationIntegrationTests() {
  /** The provider IDs the class annotation maps CAS and LDAP to. */
  companion object {
    const val CAS_PROVIDER_ID = "6e3d1f4b-0c2a-4a8e-9d7f-3b5c1e2a4f60"
    const val LDAP_PROVIDER_ID = "2c62a4a8-9a1a-4e0e-9c4b-2f7fd2e0f0f5"
  }

  @MockitoBean lateinit var migrationExecutor: MigrationExecutor

  protected val ghostUser: UUID by lazy {
    jdbcClient
        .sql("""SELECT id FROM "user"."user" WHERE username = '__ghost_user__'""")
        .query(UUID::class.java)
        .single()
  }

  @BeforeAll
  fun migrateSteps() {
    val migrator = createBean<Migrator>()
    migrator.migrateUsers()
    migrator.migrateRooms()
    migrator.migrateAnnouncements()
    val qnaMigrator = createBean<QnaMigrator>()
    qnaMigrator.migrateSettings()
    qnaMigrator.migratePostsAndRelatedData()
    createBean<ViolationReportMigrator>().migrateViolationReports()
  }

  protected fun uuid(id: String): UUID = UuidHelper.stringToUuid(id)!!

  /** The row of [id] in [table], with each column as text, or null if there is none. */
  protected fun row(table: String, id: UUID): Map<String, String?>? =
      jdbcClient
          .sql("SELECT * FROM $table WHERE id = :id")
          .param("id", id)
          .query { rs, _ ->
            (1..rs.metaData.columnCount).associate {
              rs.metaData.getColumnName(it) to
                  if (rs.metaData.getColumnTypeName(it) == "timestamptz")
                      rs.getObject(it, OffsetDateTime::class.java)?.toInstant()?.toString()
                  else rs.getObject(it)?.toString()
            }
          }
          .optional()
          .orElse(null)
}
