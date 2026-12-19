package com.keltam.kore.gradle

import org.gradle.testkit.runner.BuildResult
import org.gradle.testkit.runner.TaskOutcome
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class KoreStartTest : KorePluginTestKit() {
    @Test
    fun givenKmpApp_whenImporting_thenGeneratesStartInConfiguredPackageWithoutCompiling() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            kotlin { jvm() }
            kore {
                app()
                packageName.set("com.ejemplo.sync")
            }
            """,
        )

        val home = fixture.resolve("test-home").apply { mkdir() }
        val result = runner(
            fixture,
            ":consumer:prepareKotlinIdeaImport",
            "-Pkore.mcp=true",
            "-Duser.home=${home.absolutePath}",
        ).build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:generateKoreStart")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:generateJvmKoreMcp")?.outcome)
        assertTrue(result.tasks.none { it.path.substringAfterLast(':').startsWith("compile") })
        val generated = fixture
            .resolve(
                "consumer/build/generated/kore/start/kotlin/com/ejemplo/sync/KoreStart.kt",
            ).readText()
        assertContains(generated, "package `com`.`ejemplo`.`sync`")
        assertContains(generated, "fun startKore(config: KoinAppDeclaration): KoinApplication")
        assertContains(generated, "fun startKore(): KoinApplication")
        assertTrue(generated.indexOf("config()") < generated.indexOf("modules(koreModules)"))
    }

    @Test
    fun givenAndroidApp_whenSyncing_thenGeneratesStartWithoutCompiling() {
        val fixture = androidFixture(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$kotlinVersion" apply false
                id("com.android.application") version "$agpVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            android {
                ${androidSdkConfig(
                "com.ejemplo.android",
                app = true,
            )}
            }
            repositories {
                google()
                mavenCentral()
            }
            """,
            withKoreBuild = true,
        )
        val result = runner(fixture, ":consumer:generateDebugSources", "--configuration-cache").build()
        assertSyncStart(fixture, result, "com.ejemplo.android")
    }

    @Test
    fun givenKmpAndroidApp_whenImporting_thenGeneratesStartWithoutCompiling() {
        val fixture = androidFixture(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.android.kotlin.multiplatform.library") version "$agpVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            kotlin {
                android {
                    ${androidSdkConfig("com.ejemplo.kmp.android")}
                }
            }
            kore { app() }
            """,
        )
        val result = runner(fixture, ":consumer:prepareKotlinIdeaImport").build()
        assertSyncStart(fixture, result, "com.ejemplo.kmp.android")
    }

    private fun assertSyncStart(
        fixture: File,
        result: BuildResult,
        packageName: String,
    ) {
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:generateKoreStart")?.outcome)
        // Solo cuentan las tareas de la app: las del build de Kore incluido se compilan para poder usarlo. KSP sí
        // puede correr en el sync de Android, porque AGP prepara sus fuentes generadas; startKore no depende de él.
        val unexpectedTasks = result.tasks.map { it.path }.filter { path ->
            val name = path.substringAfterLast(':')
            path.startsWith(":consumer:") && name.startsWith("compile") && "Kotlin" in name
        }
        assertTrue(unexpectedTasks.isEmpty(), "Tareas de compilación durante el sync: $unexpectedTasks")
        val segments = packageName.split('.')
        val generated = fixture
            .resolve("consumer/build/generated/kore/start/kotlin")
            .resolve(segments.joinToString("/"))
            .resolve("KoreStart.kt")
        assertTrue(generated.isFile, "No se generó $generated")
        assertContains(generated.readText(), "package ${segments.joinToString(".") { "`$it`" }}")
    }

    @Test
    fun givenJvmApp_whenGeneratingStartTwice_thenReusesConfigurationCache() {
        val fixture = jvmAppFixture()
        val first = runner(fixture, ":consumer:prepareKotlinIdeaImport", "--configuration-cache").build()
        assertEquals(TaskOutcome.SUCCESS, first.task(":consumer:generateKoreStart")?.outcome)

        val second = runner(fixture, ":consumer:prepareKotlinIdeaImport", "--configuration-cache").build()
        assertEquals(TaskOutcome.UP_TO_DATE, second.task(":consumer:generateKoreStart")?.outcome)
        assertContains(second.output, "Reusing configuration cache.")
    }
}
