package com.keltam.kore.gradle

import org.gradle.testkit.runner.TaskOutcome
import java.io.File
import java.nio.file.FileSystems
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

internal class KoreMcpPluginTest : KorePluginTestKit() {
    @Test
    fun givenCliVectors_whenComputingMcpIdentity_thenMatchesCli() {
        assertEquals("e71b271ed7e4189e400b15e5ea20ef46", mcpProjectId("com.ejemplo.config", "Notas"))
        assertEquals("adc0ad60dd43ed84d84ae8e1ea140565", mcpProjectId("com.ejemplo.config", ""))
    }

    @Test
    fun givenAndroidApp_whenEnablingMcp_thenOnlyDebuggableVariantsGetBridgeAndToken() {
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
            kore {
                packageName.set("com.ejemplo.distinto")
                androidHost("com.ejemplo.shared")
            }
            repositories {
                google()
                mavenCentral()
            }
            tasks.register("mcpClasspaths") {
                doLast {
                    for (variant in listOf("debug", "release")) {
                        for (kind in listOf("Compile", "Runtime")) {
                            val configuration = configurations.getByName("${'$'}variant${'$'}{kind}Classpath")
                            val modules = configuration.incoming.resolutionResult.allComponents.mapNotNull {
                                it.moduleVersion?.name
                            }.toSet()
                            println("${'$'}variant${'$'}kind=${'$'}{modules.filter { it in setOf("kore-driver", "kore-mcp") }.sorted()}")
                        }
                    }
                }
            }
            """,
            withKoreBuild = true,
        )
        fixture.resolve("gradle.properties").appendText("android.useAndroidX=true\n")
        fixture
            .resolve(
                "kore.json",
            ).writeText("""{"basePackage":"com.ejemplo.config","name":"Notas","mcp":{"port":40731}}""")
        val home = fixture.resolve("test-home").apply { mkdir() }
        val token = "ab".repeat(32)
        val tokenDir = home.resolve(".kore/mcp")
        val tokenFile = tokenDir.resolve("token")
        if ("posix" in FileSystems.getDefault().supportedFileAttributeViews()) {
            Files.createDirectories(
                tokenDir.toPath(),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")),
            )
            Files.createFile(
                tokenFile.toPath(),
                PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")),
            )
        } else {
            tokenDir.mkdirs()
        }
        tokenFile.writeText(token)
        val homeProperty = "-Duser.home=${home.absolutePath}"
        val disabled = runner(fixture, ":consumer:mcpClasspaths", ":consumer:generateKoreStart", homeProperty).build()
        for (variant in listOf("debug", "release")) {
            for (kind in listOf("Compile", "Runtime")) assertContains(disabled.output, "$variant$kind=[]")
        }
        assertFalse(fixture.resolve("consumer/build/generated/kore/mcp").exists())

        fixture.resolve("local.properties").appendText("kore.mcp=true\n")
        val enabled = runner(
            fixture,
            ":consumer:mcpClasspaths",
            ":consumer:generateDebugSources",
            ":consumer:generateKoreStart",
            homeProperty,
        ).build()
        for (kind in listOf("Compile", "Runtime")) {
            assertContains(enabled.output, "debug$kind=[kore-driver, kore-mcp]")
            assertContains(enabled.output, "release$kind=[]")
        }
        assertEquals(TaskOutcome.SUCCESS, enabled.task(":consumer:generateDebugKoreMcp")?.outcome)
        assertContains(
            listOf(TaskOutcome.SUCCESS, TaskOutcome.UP_TO_DATE),
            enabled.task(":consumer:generateKoreStart")?.outcome,
        )
        val release = runner(fixture, "assembleRelease", homeProperty).buildAndFail()
        assertContains(release.output, "desactiva kore.mcp para empaquetar (assembleRelease)")
        val generated = fixture.resolve("consumer/build/generated/kore")
        val debug = generated.resolve("mcp/Debug/KoreMcpStart.kt").readText()
        val debugStart = generated.resolve("start/debug/kotlin/com/ejemplo/android/KoreStart.kt").readText()
        assertContains(debug, "package `com`.`ejemplo`.`android`")
        assertContains(debugStart, "package `com`.`ejemplo`.`android`")
        assertContains(debug, "@OptIn(com.keltam.kore.KoreInternalApi::class)")
        assertContains(debugStart, "startKoreBridge(")
        val releaseStart = generated.resolve("start/kotlin/com/ejemplo/android/KoreStart.kt").readText()
        assertContains(releaseStart, "package `com`.`ejemplo`.`android`")
        assertContains(debugStart, "`com`.`ejemplo`.`shared`.startKore(config)")
        val projectId = "e71b271ed7e4189e400b15e5ea20ef46"
        val key = mcpProjectKey(token, projectId)
        assertContains(debug, """40731, "$projectId", "$key",""")
        assertFalse(token in debug)
        assertFalse(token in enabled.output)
        assertFalse(
            generated.resolve("start/kotlin").walkTopDown().filter(File::isFile).any {
                val source = it.readText()
                token in source || "startKoreBridge(" in source
            },
        )
        val overridden = runner(fixture, ":consumer:mcpClasspaths", "-Pkore.mcp=false", homeProperty).build()
        assertContains(overridden.output, "debugCompile=[]")
        assertContains(overridden.output, "releaseRuntime=[]")
    }

    @Test
    fun givenMcpOnDesktopAndWeb_whenSelectingTasks_thenBlocksDistributionsAndAllowsDevelopment() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            repositories {
                google()
                mavenCentral()
            }
            kotlin {
                jvm("desktop")
                js { browser(); binaries.executable() }
                wasmJs { browser(); binaries.executable() }
            }
            kore { app(); packageName.set("com.ejemplo.mcp") }
            // Nombres de las tareas que instala Compose Desktop.
            tasks.register("packageDmg")
            tasks.register("createDistributable")
            tasks.register("proguardReleaseJars")
            tasks.register("distZip")
            tasks.named("build") { dependsOn("jsBrowserDistribution") }
            tasks.register("desarrollo") { doLast { println("desarrollo") } }
            """,
            withKoreBuild = true,
        )
        val home = fixture.resolve("test-home").apply { mkdir() }
        val homeProperty = "-Duser.home=${home.absolutePath}"
        for (name in listOf(
            "packageDmg",
            "createDistributable",
            "proguardReleaseJars",
            "jsBrowserProductionWebpack",
            "jsBrowserDistribution",
            "wasmJsBrowserDistribution",
            "distZip",
        )) {
            val task = if (name == "distZip") "consumer:$name" else ":consumer:$name"
            val result = runner(fixture, task, "-Pkore.mcp=true", homeProperty, "--dry-run").buildAndFail()
            assertContains(result.output, "desactiva kore.mcp para empaquetar ($name)")
        }
        val build = runner(
            fixture,
            ":consumer:build",
            "-Pkore.mcp=true",
            "-Pkore.ios=false",
            homeProperty,
            "--dry-run",
        ).build()
        assertContains(build.output, ":consumer:jsBrowserDistribution SKIPPED")
        val dev = runner(fixture, ":consumer:desarrollo", "-Pkore.mcp=true", homeProperty).build()
        assertEquals(TaskOutcome.SUCCESS, dev.task(":consumer:desarrollo")?.outcome)
        val disabled = runner(fixture, ":consumer:packageDmg", "-Pkore.mcp=false", "--dry-run").build()
        assertContains(disabled.output, ":consumer:packageDmg SKIPPED")
    }

    @Test
    fun givenMcp_whenBuildingAggregates_thenSkipsIndirectDistributions() {
        val fixture = androidFixture(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            repositories {
                google()
                mavenCentral()
            }
            kotlin {
                jvm("desktop")
                js { browser(); binaries.executable() }
            }
            kore { app(); packageName.set("com.ejemplo.web") }
            tasks.register("packageDmg") {
                doLast { error("packageDmg no debe ejecutar sus acciones") }
            }
            tasks.named("jsBrowserDistribution") {
                doFirst { error("jsBrowserDistribution no debe ejecutar sus acciones") }
            }
            tasks.named("build") { dependsOn("jsBrowserDistribution") }
            tasks.named("assemble") {
                dependsOn("jsBrowserDistribution")
                doLast { println("assemble completado") }
            }
            tasks.register("releaseAll") {
                dependsOn("jsBrowserDistribution", "packageDmg")
                doLast { println("releaseAll completado") }
            }
            """,
            withKoreBuild = true,
        )
        fixture.resolve("consumer/src/commonMain/kotlin/Main.kt").apply {
            parentFile.mkdirs()
            writeText("fun main() = Unit\n")
        }
        val home = fixture.resolve("test-home").apply { mkdir() }
        val result = runner(
            fixture,
            ":consumer:build",
            ":consumer:assemble",
            ":consumer:releaseAll",
            "-Pkore.mcp=true",
            "-Pkore.ios=false",
            "-Duser.home=${home.absolutePath}",
        ).build()
        for (name in listOf("jsBrowserDistribution", "packageDmg")) {
            assertEquals(TaskOutcome.SKIPPED, result.task(":consumer:$name")?.outcome)
            assertContains(result.output, "Kore (:consumer:$name): se omite la distribución con kore.mcp activo.")
        }
        for (name in listOf("build", "assemble", "releaseAll")) {
            assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:$name")?.outcome)
        }
    }

    @Test
    fun givenSiblingSharedModule_whenConfiguringLauncher_thenFindsJvmTarget() {
        val fixture = androidFixture(
            """
            plugins {
                id("com.android.application")
                id("com.keltam.kore") version "$koreVersion"
            }
            repositories {
                google()
                mavenCentral()
            }
            android {
                ${androidSdkConfig(
                "com.ejemplo.launcher",
                app = true,
            )}
            }
            kore { androidHost("com.ejemplo.shared") }
            dependencies { implementation(project(":shared")) }
            """,
            withKoreBuild = true,
        )
        // Como en kore init, el launcher y el módulo compartido ven las mismas clases de Kotlin.
        fixture.resolve("build.gradle.kts").writeText(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion" apply false
                id("com.android.application") version "$agpVersion" apply false
            }
            """.trimIndent(),
        )
        fixture.resolve("settings.gradle.kts").appendText("\ninclude(\":shared\")\n")
        fixture.moduleScript(":shared").apply {
            parentFile.mkdirs()
            writeText(
                """
                plugins { id("org.jetbrains.kotlin.multiplatform") }
                repositories {
                    google()
                    mavenCentral()
                }
                group = "com.ejemplo.shared"
                kotlin { jvm("desktop") }
                """.trimIndent(),
            )
        }
        val home = fixture.resolve("test-home").apply { mkdir() }
        val args = arrayOf("-Pkore.mcp=true", "-Duser.home=${home.absolutePath}")
        val result = runner(fixture, ":consumer:generateDebugKoreMcp", *args).build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:generateDebugKoreMcp")?.outcome)
        val bridge = fixture.resolve("consumer/build/generated/kore/mcp/Debug/KoreMcpStart.kt").readText()
        assertContains(bridge, "\", true)")
        val release = runner(fixture, ":consumer:assembleRelease", *args).buildAndFail()
        assertContains(release.output, "desactiva kore.mcp para empaquetar (assembleRelease)")
    }
}
