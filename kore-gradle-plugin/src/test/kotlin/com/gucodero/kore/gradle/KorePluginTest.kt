package com.gucodero.kore.gradle

import org.gradle.testkit.runner.GradleRunner
import org.gradle.testkit.runner.TaskOutcome
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class KorePluginTest {
    @get:Rule
    val temporaryFolder = TemporaryFolder()

    private val kotlinVersion = System.getProperty("kotlinVersion")
    private val kspVersion = System.getProperty("kspVersion")
    private val koreVersion = System.getProperty("koreVersion")
    private val ktorfitVersion = System.getProperty("ktorfitVersion")

    @Test
    fun `JVM infiere application y aplica KSP desde el classpath`() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion" apply false
                id("com.gucodero.kore") version "$koreVersion"
                id("application")
            }
            group = "com.ejemplo.demo"
            kore {
                exclude(":feature:notes", ":feature:about")
                compose()
                testing()
            }
            ${diagnostics("implementation", "ksp", "testImplementation")}
            """,
        )
        val result = runner(fixture, ":consumer:diagnose").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:diagnose")?.outcome)
        assertContains(result.output, "runtime=${listOf(coordinate("kore"), coordinate("kore-compose")).sorted().joinToString(",")}")
        assertContains(result.output, "processors=${coordinate("kore-compiler")}")
        assertContains(result.output, "tests=${coordinate("kore-test")}")
        assertContains(result.output, "kore.moduleId=:consumer")
        assertContains(result.output, "kore.app=true")
        assertContains(result.output, "kore.package=com.ejemplo.demo")
        assertContains(result.output, "kore.exclude=:feature:notes,:feature:about")
    }

    @Test
    fun `JVM sin app omite el argumento kore app`() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.gucodero.kore") version "$koreVersion"
            }
            ${diagnostics("implementation", "ksp", "testImplementation")}
            """,
        )
        val result = runner(fixture, ":consumer:diagnose").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:diagnose")?.outcome)
        assertContains(result.output, "kore.moduleId=:consumer")
        assertFalse(result.output.lineSequence().any { it.startsWith("kore.app=") })
    }

    @Test
    fun `KMP configura commonMain y usa Maven aunque exista un proyecto kore`() {
        val fixture = fixture(
            """
            plugins {
                id("com.gucodero.kore") version "$koreVersion"
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
            }
            group = "com.ejemplo.otro"
            kotlin { jvm() }
            // Fuerza una tarea KSP del target, sin resolver su classpath.
            dependencies { add("kspJvm", "${coordinate("kore-compiler")}") }
            kore {
                app()
                packageName.set("com.ejemplo.kmp")
                ktorfit()
                testing()
            }
            ${diagnostics("commonMainImplementation", "kspCommonMainMetadata", "commonTestImplementation")}
            tasks.named("diagnose") {
                doLast {
                    val generated = layout.buildDirectory.dir("generated/ksp/metadata/commonMain/kotlin").get().asFile
                    check(generated in kotlin.sourceSets.getByName("commonMain").kotlin.srcDirs)
                    for (taskName in listOf("compileKotlinJvm", "kspKotlinJvm")) {
                        val compilationTask = tasks.named(taskName).get()
                        check("kspCommonMainKotlinMetadata" in compilationTask.dependsOn)
                    }
                }
            }
            """,
            withKoreProject = true,
        )
        val result = runner(fixture, ":consumer:diagnose").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:diagnose")?.outcome)
        val runtime = listOf(coordinate("kore"), coordinate("kore-ktorfit")).sorted().joinToString(",")
        assertContains(result.output, "runtime=$runtime")
        val ktorfit = "de.jensklingenberg.ktorfit:ktorfit-ksp:$ktorfitVersion"
        assertContains(result.output, "processors=${coordinate("kore-compiler")},$ktorfit")
        assertContains(result.output, "tests=${coordinate("kore-test")}")
        assertContains(result.output, "kore.moduleId=:consumer")
        assertContains(result.output, "kore.app=true")
        assertContains(result.output, "kore.package=com.ejemplo.kmp")
    }

    @Test
    fun `falla con instrucciones si KSP no esta en el classpath`() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
                id("com.gucodero.kore") version "$koreVersion"
            }
            """,
        )
        val result = runner(fixture, ":consumer:help").buildAndFail()
        assertContains(result.output, "Kore (:consumer) requiere KSP")
        assertContains(result.output, "Declara id(\"com.google.devtools.ksp\")")
    }

    @Test
    fun `falla si una app no tiene paquete`() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.gucodero.kore") version "$koreVersion"
            }
            group = ""
            kore { app() }
            """,
        )
        val result = runner(fixture, ":consumer:help").buildAndFail()
        assertContains(result.output, "Kore (:consumer): la app necesita un paquete")
    }

    @Test
    fun `Groovy configura app y exclusiones`() {
        val fixture = fixture(
            """
            plugins {
                id 'org.jetbrains.kotlin.jvm' version '$kotlinVersion'
                id 'com.google.devtools.ksp' version '$kspVersion'
                id 'com.gucodero.kore' version '$koreVersion'
            }
            group = 'com.ejemplo.groovy'
            kore {
                app()
                exclude(':feature:notes', ':feature:about')
            }
            tasks.register('diagnose') {
                doLast {
                    println('kore.app=' + project.ksp.arguments['kore.app'])
                    println('kore.exclude=' + project.ksp.arguments['kore.exclude'])
                }
            }
            """,
            scriptName = "build.gradle",
        )
        val result = runner(fixture, ":consumer:diagnose").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:diagnose")?.outcome)
        assertContains(result.output, "kore.app=true")
        assertContains(result.output, "kore.exclude=:feature:notes,:feature:about")
    }

    private fun coordinate(artifact: String) = "com.gucodero.kore:$artifact:$koreVersion"

    private fun fixture(
        script: String,
        withKoreProject: Boolean = false,
        scriptName: String = "build.gradle.kts",
    ): File =
        temporaryFolder.newFolder().apply {
            val modules = if (withKoreProject) """include(":kore")""" else ""
            val repository = System.getProperty("testPluginRepository")
            resolve("settings.gradle.kts").writeText(
                """
                pluginManagement {
                    repositories {
                        maven {
                            url = uri("$repository")
                            content { includeGroup("com.gucodero.kore") }
                            metadataSources {
                                mavenPom()
                                ignoreGradleMetadataRedirection()
                            }
                        }
                        gradlePluginPortal()
                        mavenCentral()
                        google()
                    }
                }
                rootProject.name = "consumer-build"
                include(":consumer")
                $modules
                """.trimIndent(),
            )
            val consumer = resolve("consumer").apply { mkdirs() }
            consumer.resolve(scriptName).writeText(script.trimIndent())
            if (withKoreProject) {
                resolve("kore").mkdirs()
                consumer.resolve("src/commonMain/kotlin/Sample.kt").apply {
                    parentFile.mkdirs()
                    writeText("class Sample")
                }
                consumer.resolve("src/jvmMain/kotlin/Platform.kt").apply {
                    parentFile.mkdirs()
                    writeText("class Platform")
                }
            }
        }

    private fun runner(fixture: File, task: String): GradleRunner = GradleRunner.create()
        .withProjectDir(fixture)
        .withArguments(task, "--stacktrace", "--no-configuration-cache")

    private fun diagnostics(runtime: String, processors: String, tests: String): String = """
        fun coordinates(configuration: String): String =
            configurations.getByName(configuration).dependencies.map { dependency ->
                when (dependency) {
                    is org.gradle.api.artifacts.ProjectDependency -> dependency.path
                    else -> "${'$'}{dependency.group}:${'$'}{dependency.name}:${'$'}{dependency.version}"
                }
            }.sorted().joinToString(",")

        tasks.register("diagnose") {
            doLast {
                println("runtime=${'$'}{coordinates("$runtime")}")
                println("processors=${'$'}{coordinates("$processors")}")
                println("tests=${'$'}{coordinates("$tests")}")
                project.extensions.getByType<com.google.devtools.ksp.gradle.KspExtension>()
                    .arguments.toSortedMap().forEach { (key, value) -> println("${'$'}key=${'$'}value") }
            }
        }
    """.trimIndent()
}
