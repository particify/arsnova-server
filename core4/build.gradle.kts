import java.util.concurrent.Callable
import org.gradle.kotlin.dsl.withType
import org.springframework.boot.gradle.tasks.aot.AbstractAot

plugins {
  jacoco
  id("net.particify.arsnova.password-dictionaries")
  `java-test-fixtures`
  alias(libs.plugins.detekt)
  alias(libs.plugins.graalvm.native)
  alias(libs.plugins.kapt)
  alias(libs.plugins.jib)
  alias(libs.plugins.kotlin.jvm)
  alias(libs.plugins.kotlin.spring)
  alias(libs.plugins.spotless)
  alias(libs.plugins.spring.boot)
}

java { toolchain { languageVersion = JavaLanguageVersion.of(25) } }

val debugHost = System.getenv("DEBUG_HOST") ?: "127.0.0.1"
val debugPort = System.getenv("DEBUG_PORT")?.toInt() ?: 5005
val compose = findProperty("compose") == "true"

repositories {
  mavenCentral()
  maven("https://build.shibboleth.net/nexus/content/repositories/releases/")
}

dependencies {
  implementation(platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES))
  implementation(platform(libs.spring.modulith.bom))
  implementation(platform(libs.querydsl.bom))
  implementation(project(":common"))
  implementation(libs.kotlin.reflect)
  implementation(libs.spring.actuator)
  implementation(libs.spring.cache)
  implementation(libs.spring.graphql)
  implementation(libs.spring.http.client)
  implementation(libs.spring.jpa)
  implementation(libs.spring.liquibase)
  implementation(libs.spring.mail)
  implementation(libs.spring.modulith)
  implementation(libs.spring.rabbitmq)
  implementation(libs.spring.security)
  implementation(libs.spring.security.jose)
  implementation(libs.spring.security.ldap)
  implementation(libs.spring.security.oauth2.client)
  implementation(libs.spring.security.saml)
  implementation(libs.spring.validation)
  implementation(libs.spring.websocket)
  implementation(libs.jackson.csv)
  implementation(libs.jackson.kotlin)
  implementation(libs.graphql.scalars)
  implementation(libs.querydsl.jpa)
  implementation(libs.thymeleaf.spring)
  implementation(libs.altcha)
  implementation(libs.bucket4j)
  implementation(libs.caffeine)
  implementation(libs.zxcvbn)
  compileOnly(platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES))
  compileOnly(libs.postgresql)
  developmentOnly(platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES))
  developmentOnly(libs.spring.devtools)
  runtimeOnly(libs.postgresql)
  runtimeOnly(libs.spring.modulith.actuator)
  runtimeOnly(libs.spring.modulith.events.amqp)
  runtimeOnly(libs.spring.modulith.jpa)
  runtimeOnly(libs.spring.modulith.observability)
  testFixturesApi(platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES))
  testFixturesApi(libs.spring.test) { exclude(module = "mockito-core") }
  testFixturesImplementation(libs.bouncycastle.pkix)
  testFixturesImplementation(libs.spring.security.jose)
  testFixturesImplementation(libs.spring.security.saml)
  testImplementation(libs.kotlin.junit)
  testImplementation(libs.reactor.test)
  testImplementation(libs.spring.test) { exclude(module = "mockito-core") }
  testImplementation(libs.spring.graphql.test)
  testImplementation(libs.spring.liquibase.test)
  testImplementation(libs.spring.modulith.test)
  testImplementation(libs.spring.boot.security.test)
  testImplementation(libs.spring.security.test)
  testImplementation(libs.spring.testcontainers)
  testImplementation(libs.spring.webmvc.test)
  testImplementation(libs.testcontainers.postgresql)
  testImplementation(libs.unboundid.ldapsdk)
  testRuntimeOnly(libs.junit.launcher)
  kapt(platform(libs.querydsl.bom))
  kapt(variantOf(libs.querydsl.apt) { classifier("jakarta") })
  kaptTest(platform(libs.querydsl.bom))
  kaptTest(variantOf(libs.querydsl.apt) { classifier("jakarta") })

  if (compose) {
    developmentOnly(libs.spring.docker)
  }

  constraints {
    // Hibernate 7.4 applies User's @SoftDelete to its roles join table, see HHH-20652.
    implementation(libs.hibernate.core) { version { strictly(libs.versions.hibernate.get()) } }
    implementation(libs.opensaml.api)
    implementation(libs.opensaml.impl)
    testFixturesImplementation(libs.hibernate.core) {
      version { strictly(libs.versions.hibernate.get()) }
    }
    testFixturesImplementation(libs.opensaml.api)
    testFixturesImplementation(libs.opensaml.impl)
  }
}

kotlin { compilerOptions { freeCompilerArgs.addAll("-Xjsr305=strict") } }

// Lets a project that builds on this one run these tests against its own runtime classpath. Only
// the capability selects it, so resolving this project as a dependency is unaffected.
val testSuiteDependencies = configurations.dependencyScope("testSuiteDependencies")

dependencies { testSuiteDependencies(project(path)) }

configurations.consumable("testSuiteRuntimeElements") {
  extendsFrom(
      configurations.testImplementation.get(),
      configurations.testRuntimeOnly.get(),
      testSuiteDependencies.get())
  attributes {
    attribute(Usage.USAGE_ATTRIBUTE, objects.named(Usage.JAVA_RUNTIME))
    attribute(Category.CATEGORY_ATTRIBUTE, objects.named(Category.LIBRARY))
  }
  outgoing {
    capability("${project.group}:${project.name}-test-suite:${project.version}")
    val output = sourceSets.test.get().output
    artifacts(provider { output.files }) { builtBy(output) }
  }
}

tasks.bootRun {
  args =
      listOf(
          "--spring.profiles.active=dev",
          "--spring.config.additional-location=optional:classpath:application-local.yaml")
  debugOptions {
    host = debugHost
    port = debugPort
  }
}

tasks.withType<Test> {
  useJUnitPlatform()
  // CI runs only this project's tests, so they take those of the included build along.
  dependsOn(gradle.includedBuild("build-logic").task(":test"))
  // The application contexts the test context cache keeps come close to 1g.
  maxHeapSize = "1536m"
}

// Spring Modulith keeps the module model until the JVM exits, so it gets a JVM of its own rather
// than sitting next to the application contexts the test context cache keeps.
val modularityTests = "net.particify.arsnova.core4.ModularityTests"

val modularityTest =
    tasks.register<Test>("modularityTest") {
      description = "Runs $modularityTests."
      group = LifecycleBasePlugin.VERIFICATION_GROUP
      testClassesDirs = sourceSets.test.get().output.classesDirs
      // Without the AOT output even with -Paot: its generated classes in the application's packages
      // would be analyzed as part of the modules.
      classpath =
          withoutAot(
              sourceSets.test.get().runtimeClasspath,
              "aotTest",
              "processTestAot",
              sourceSets.test.get().output,
              sourceSets.main.get().output,
              configurations.testRuntimeClasspath)
      filter { includeTestsMatching(modularityTests) }
      extensions.configure<JacocoTaskExtension> { isEnabled = false }
      mustRunAfter(tasks.test)
    }

tasks.test {
  filter { excludeTestsMatching(modularityTests) }
  finalizedBy(modularityTest)
}

// AOT processing decides at build time which beans exist, so the environment the build runs in
// must not reach it: any environment variable can set a property.
tasks.withType<AbstractAot>().configureEach { environment = emptyMap() }

// The Spring Boot plugin puts the AOT output on these classpaths, so every run and test would build
// it although only spring.aot.enabled uses it. -Paot keeps the plugin's classpaths and runs the
// application and the tests in AOT mode.
if (!providers.gradleProperty("aot").isPresent) {
  tasks.bootRun {
    classpath =
        withoutAot(
            classpath,
            "aot",
            "processAot",
            sourceSets.main.get().output,
            configurations.runtimeClasspath)
  }
  tasks.test {
    classpath =
        withoutAot(
            classpath,
            "aotTest",
            "processTestAot",
            sourceSets.test.get().output,
            sourceSets.main.get().output,
            configurations.testRuntimeClasspath)
  }
} else {
  tasks.bootRun {
    systemProperty("spring.aot.enabled", true)
    // Only this system property keeps devtools' restart class loader out, which would load the
    // generated classes apart from the library classes in the same packages they access.
    systemProperty("spring.devtools.restart.enabled", false)
  }
  tasks.test { systemProperty("spring.aot.enabled", true) }
}

/** A plain file list carries no task dependencies, so those of what remains are added back. */
fun withoutAot(
    classpath: FileCollection,
    sourceSet: String,
    task: String,
    vararg producers: Any
): FileCollection {
  val aotOutput = sourceSets[sourceSet].output
  val aotClasses = tasks.named<AbstractAot>(task).flatMap { it.classesOutput }
  return files(Callable { classpath.files - aotOutput.files - aotClasses.get().asFile })
      .builtBy(*producers)
}

jib {
  from { setImage(libs.versions.eclipse.temurin.container.image) }
  container.user = "65532:65532"
  // Spring Boot adds developmentOnly to runtimeClasspath, which Jib packages by default.
  configurationName = "productionRuntimeClasspath"
}

// Jib packages the jars of its configuration but not the AOT output, so that goes in as a jar.
val aotJar =
    tasks.register<Jar>("aotJar") {
      archiveClassifier = "aot"
      from(
          sourceSets["aot"].output,
          tasks.named<AbstractAot>("processAot").flatMap { it.classesOutput })
    }

dependencies { productionRuntimeClasspath(files(aotJar)) }

tasks.jacocoTestReport { reports { csv.required.set(true) } }

detekt {
  toolVersion = libs.versions.detekt.get()
  buildUponDefaultConfig = true
  config.setFrom("detekt.yaml")
  // Only the main and test source sets are analyzed by default.
  source.from(
      "src/testFixtures/kotlin", "../build-logic/src/main/kotlin", "../build-logic/src/test/kotlin")
}

spotless {
  ratchetFrom("origin/master")
  kotlin {
    // Without a target, Spotless formats every source set, generated ones included, which makes
    // it compile the project and run AOT processing first.
    target("src/**/*.kt")
    ktfmt(libs.versions.ktfmt.get())
    licenseHeader("/* Copyright \$YEAR Particify GmbH\n * SPDX-License-Identifier: MIT\n */")
  }
  kotlinGradle { ktfmt(libs.versions.ktfmt.get()) }
  yaml {
    target("**/*.yaml", "**/*.yml")
    targetExclude("build/**")
    prettier()
  }
  format("graphqls") {
    target("**/*.graphqls")
    targetExclude("build/**", "**/schema.graphqls")
    prettier(mapOf("prettier" to libs.versions.prettier.asProvider().get()))
  }
  format("toml") {
    target("**/*.toml")
    targetExclude("build/**")
    prettier(
            mapOf(
                "prettier" to libs.versions.prettier.asProvider().get(),
                "prettier-plugin-toml" to libs.versions.prettier.toml.get()))
        .config(mapOf("plugins" to listOf("prettier-plugin-toml")))
  }
  format("xml") {
    target("**/*.xml")
    targetExclude("build/**")
    prettier(
            mapOf(
                "prettier" to libs.versions.prettier.asProvider().get(),
                "@prettier/plugin-xml" to libs.versions.prettier.xml.get()))
        .config(mapOf("plugins" to listOf("@prettier/plugin-xml")))
  }

  tasks.withType<Jar> { duplicatesStrategy = DuplicatesStrategy.EXCLUDE }
}

// The zxcvbn-ts packages whose word lists the password-dictionaries plugin generates into the
// resources: every entry of their own version catalog.
val dictionaryCatalog = versionCatalogs.named("passwordDictionaries")

dictionaryCatalog.libraryAliases.forEach { alias ->
  dependencies {
    passwordDictionaryPackages(dictionaryCatalog.findLibrary(alias).get()) {
      artifact {
        type = "tgz"
        extension = "tgz"
      }
    }
  }
}
