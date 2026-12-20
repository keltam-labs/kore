package com.keltam.kore.gradle

import org.gradle.testkit.runner.TaskOutcome
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

internal class KoreMocksTest : KorePluginTestKit() {
    private val coroutines = System.getProperty("coroutinesVersion")

    private fun File.addMockTest(sourceSet: String) {
        resolve("consumer/src/$sourceSet/kotlin/RepoTest.kt").apply {
            parentFile.mkdirs()
            writeText(
                """
                package com.ejemplo

                import dev.mokkery.answering.returns
                import dev.mokkery.everySuspend
                import dev.mokkery.mock
                import dev.mokkery.verifySuspend
                import kotlinx.coroutines.test.runTest
                import kotlin.test.Test
                import kotlin.test.assertEquals

                interface Repo {
                    suspend fun load(): String
                }

                class RepoTest {
                    @Test
                    fun loads() = runTest {
                        val repo = mock<Repo>()
                        everySuspend { repo.load() } returns "Kore"
                        assertEquals(
                            expected = "Kore",
                            actual = repo.load(),
                        )
                        verifySuspend { repo.load() }
                    }
                }
                """.trimIndent(),
            )
        }
    }

    private fun File.checkMocks(
        enabled: Boolean,
        mainDeclaration: String,
        applied: Boolean = enabled,
    ) {
        moduleScript(":consumer").appendText(
            """

            val consumerPlugins = pluginManager
            gradle.projectsEvaluated {
                check(consumerPlugins.hasPlugin("dev.mokkery") == $applied)
                check(configurations.getByName("$mainDeclaration").allDependencies.none { it.group == "dev.mokkery" })
                configurations.findByName("kotlinCompilerPluginClasspathMain")?.let { mainPlugins ->
                    check(mainPlugins.allDependencies.none { it.group == "dev.mokkery" })
                }
                if (!$enabled) {
                    check(configurations.none { c -> c.dependencies.any { it.group == "dev.mokkery" } })
                }
            }
            """.trimIndent().let {
                "\n$it\n"
            },
        )
    }

    private fun File.runMockTest(
        task: String,
        mainClasspath: String = "compileClasspath",
        target: String? = null,
    ) {
        val configuration = if (target == null) {
            "\"$mainClasspath\""
        } else {
            """kotlin.targets.getByName("$target").compilations.getByName("main").compileDependencyConfigurationName"""
        }
        moduleScript(":consumer").appendText(
            """

            val productionConfigurations = configurations
            val productionClasspathName by lazy { $configuration }
            tasks.register("checkMainClasspath") {
                doLast {
                    val productionClasspath = productionConfigurations.getByName(productionClasspathName)
                    val components = productionClasspath.incoming.resolutionResult.allComponents
                    check(components.none { it.moduleVersion?.group == "dev.mokkery" }) {
                        "Mokkery en ${'$'}{productionClasspath.name}: ${'$'}components"
                    }
                }
            }
            """.trimIndent().let {
                "\n$it\n"
            },
        )
        val result = runner(this, ":consumer:$task", ":consumer:checkMainClasspath", "--no-configuration-cache").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:$task")?.outcome)
    }

    private fun desktopProject(): File = fixture(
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
            sourceSets.commonTest.dependencies {
                implementation(kotlin("test"))
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:$coroutines")
            }
        }
        """,
        withKoreBuild = true,
    )

    @Test
    fun runsCommonTestOnDesktop() {
        val project = desktopProject()
        project.addMockTest("commonTest")
        project.checkMocks(true, "commonMainImplementation")
        project.runMockTest(
            "desktopTest",
            target = "desktop",
        )
    }

    @Test
    fun runsJvmTestWithoutAddingMocksToMain() {
        val project = jvmAppFixture(withKoreBuild = true)
        project.moduleScript(":consumer").appendText(
            """
            dependencies {
                testImplementation(kotlin("test-junit"))
                testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:$coroutines")
            }
            """.trimIndent().let {
                "\n$it\n"
            },
        )
        project.addMockTest("test")
        project.checkMocks(true, "implementation")
        project.runMockTest("test")

        // El archivo debe existir antes del primer build para que Gradle lo incluya entre las entradas.
        val production = jvmAppFixture(withKoreBuild = true)
        production.writeJvmSource(
            ":consumer",
            "Main.kt",
            """
            import dev.mokkery.mock

            fun production() = mock<Runnable>()
            """,
        )
        val main = runner(production, ":consumer:compileKotlin").buildAndFail()
        assertContains(
            main.output,
            "Unresolved reference",
            ignoreCase = true,
        )
        assertContains(main.output, "Main.kt")
    }

    private fun File.checkDisabledMocks(
        mainDeclaration: String,
        testClasspath: String,
    ) {
        moduleScript(":consumer").appendText("\nkore { mocks = false }\n")
        checkMocks(
            enabled = false,
            mainDeclaration = mainDeclaration,
            applied = true,
        )
        val result = runner(this, ":consumer:dependencies", "--configuration", testClasspath).build()
        assertFalse("dev.mokkery" in result.output)
        assertFalse("[Kore] Mokkery" in result.output)
    }

    @Test
    fun disablesCompilerPluginAndRuntime() {
        jvmAppFixture(withKoreBuild = true).checkDisabledMocks(
            mainDeclaration = "implementation",
            testClasspath = "testRuntimeClasspath",
        )
    }

    @Test
    fun disablesMocksInMultiplatform() {
        desktopProject().checkDisabledMocks(
            mainDeclaration = "commonMainImplementation",
            testClasspath = "desktopTestRuntimeClasspath",
        )
    }

    @Test
    fun disablesMocksWithBuiltInAndroidKotlin() {
        androidAppProject().checkDisabledMocks(
            mainDeclaration = "implementation",
            testClasspath = "debugUnitTestRuntimeClasspath",
        )
    }

    @Test
    fun disabledMocksDoNotWarnWithIncompatibleKotlin() {
        val project = incompatibleProject()
        project.moduleScript(":consumer").appendText("\nkore { mocks = false }\n")
        project.checkMocks(
            enabled = false,
            mainDeclaration = "implementation",
        )
        val result = runner(project, ":consumer:help").build()
        assertFalse("[Kore] Mokkery" in result.output)
    }

    private fun incompatibleProject(): File = fixture(
        """
        plugins {
            id("org.jetbrains.kotlin.jvm") version "2.4.21"
            id("com.google.devtools.ksp") version "$kspVersion"
            id("com.keltam.kore") version "$koreVersion"
        }
        kore { namedArguments = false }
        """,
    )

    @Test
    fun warnsOnceEvenWithE3Disabled() {
        val project = incompatibleProject()
        project.checkMocks(false, "implementation")
        project.resolve("settings.gradle.kts").appendText("\ninclude(\":other\")\n")
        project.moduleScript(":consumer").copyTo(project.moduleScript(":other"))
        val result = runner(project, ":consumer:help", ":other:help", "--parallel").build()
        val warning = "[Kore] Mokkery desactivado: requiere Kotlin 2.5.x, el proyecto usa 2.4.21."
        assertEquals(1, result.output.split(warning).size - 1)
    }

    @Test
    fun runsCommonTestOnAndroidHost() {
        val project = androidFixture(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.android.kotlin.multiplatform.library") version "$agpVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            repositories {
                google()
                mavenCentral()
            }
            kotlin {
                android {
                    ${androidSdkConfig("com.ejemplo.notes")}
                    withHostTest {}
                }
                jvm("desktop")
                sourceSets.commonTest.dependencies {
                    implementation(kotlin("test"))
                    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:$coroutines")
                }
            }
            """,
            withKoreBuild = true,
        )
        project.resolve("gradle.properties").appendText("android.useAndroidX=true\n")
        project.addMockTest("commonTest")
        project.checkMocks(true, "commonMainImplementation")
        project.runMockTest(
            "testAndroidHostTest",
            target = "android",
        )
    }

    private fun androidAppProject(): File {
        val project = androidFixture(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$kotlinVersion" apply false
                id("com.android.application") version "$agpVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            android {
                ${androidSdkConfig(
                "com.ejemplo.android",
                app = true,
            )}
            }
            kore { androidHost("com.ejemplo.shared") }
            repositories {
                google()
                mavenCentral()
            }
            dependencies {
                implementation("io.insert-koin:koin-core:${KorePlugin.versions.getProperty("koinVersion")}")
                testImplementation(kotlin("test-junit"))
                testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:$coroutines")
            }
            """,
            withKoreBuild = true,
        )
        project.resolve("consumer/src/main/AndroidManifest.xml").apply {
            parentFile.mkdirs()
            writeText("<manifest><application /></manifest>")
        }
        project.writeJvmSource(
            ":consumer",
            "Shared.kt",
            """
            package com.ejemplo.shared

            import org.koin.core.context.startKoin
            import org.koin.dsl.KoinAppDeclaration

            fun startKore(config: KoinAppDeclaration) = startKoin(appDeclaration = config)
            """,
        )
        return project
    }

    @Test
    fun runsUnitTestWithBuiltInAndroidKotlin() {
        val project = androidAppProject()
        project.addMockTest("test")
        project.checkMocks(true, "implementation")
        project.runMockTest(
            "testDebugUnitTest",
            mainClasspath = "debugCompileClasspath",
        )
    }
}
