package com.keltam.kore.gradle

import org.gradle.testkit.runner.TaskOutcome
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

internal class KoreModuleCheckTest : KorePluginTestKit() {
    @Test
    fun givenValidLayers_whenCheckingTwice_thenAcceptsGraphAndReusesConfigurationCache() {
        val fixture = layeredFixture()
        val first = runner(fixture, "check", "--configuration-cache").build()
        val task = ":features:notes:ui:koreCheckModules"
        assertEquals(TaskOutcome.SUCCESS, first.task(task)?.outcome)
        assertEquals(TaskOutcome.SUCCESS, first.task(":apps:desktop:koreCheckModules")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, first.task(":features:notes:fixture:koreCheckModules")?.outcome)

        val second = runner(fixture, "check", "--configuration-cache").build()
        assertEquals(TaskOutcome.UP_TO_DATE, second.task(task)?.outcome)
        assertContains(second.output, "Reusing configuration cache.")
    }

    @Test
    fun givenSelfDependencyInTests_whenCheckingModules_thenAllowsIt() {
        val fixture = layeredFixture()
        listOf(":features:notes:domain", ":features:notes:data", ":features:notes:ui").forEach { module ->
            fixture.moduleScript(module).appendText("\ndependencies { testImplementation(project(\"$module\")) }\n")
        }
        val result = runner(fixture, "check").build()
        listOf(":features:notes:domain", ":features:notes:data", ":features:notes:ui").forEach { module ->
            assertEquals(TaskOutcome.SUCCESS, result.task("$module:koreCheckModules")?.outcome)
        }
    }

    @Test
    fun givenForbiddenProductionDependencies_whenCheckingModules_thenRejectsModulesAndFixtures() {
        val cases = listOf(
            Triple(":features:notes:ui", ":features:about:ui", "Una feature no puede depender de ui ni de data"),
            Triple(":features:notes:data", ":features:about:data", "Una feature no puede depender de ui ni de data"),
            Triple(":features:notes:domain", ":features:notes:data", "domain solo puede depender del domain"),
            Triple(":apps:desktop", ":features:notes:fixture", "fixture solo se admite en configuraciones de test"),
            Triple(":core:http", ":features:notes:domain", "core no puede depender de features"),
            Triple(":navigation:routes", ":features:notes:domain", "navigation no puede depender de features"),
            Triple(
                ":features:notes:fixture",
                ":features:about:domain",
                "fixture solo puede depender del domain de su feature",
            ),
        )
        val fixture = layeredFixture()
        cases.forEach { (source, target, _) ->
            fixture.moduleScript(source).appendText("\ndependencies { implementation(project(\"$target\")) }\n")
        }
        cases.forEach { (source, target, rule) ->
            val result = runner(fixture, "$source:koreCheckModules").buildAndFail()
            val configuration = if (target.endsWith(":fixture")) "compileClasspath" else "implementation"
            assertContains(result.output, "Kore ($source): $configuration → $target. $rule")
        }
    }

    @Test
    fun givenProductionInheritingTestFixture_whenCheckingModules_thenRejectsIt() {
        val fixture = layeredFixture(
            extra = mapOf(
                ":apps:desktop" to """
                    val desktopTestImplementation by configurations.creating
                    dependencies { add(desktopTestImplementation.name, project(":features:notes:fixture")) }
                    configurations.named("implementation") { extendsFrom(desktopTestImplementation) }
                """,
            ),
        )
        val result = runner(fixture, ":apps:desktop:koreCheckModules").buildAndFail()
        assertContains(result.output, "Kore (:apps:desktop): compileClasspath → :features:notes:fixture.")
        assertFalse("desktopTestImplementation →" in result.output)
    }

    @Test
    fun givenIndirectFixtureInheritance_whenCheckingProduction_thenRejectsIt() {
        val fixture = layeredFixture(
            extra = mapOf(
                ":apps:desktop" to """
                    dependencies { testImplementation(project(":features:notes:fixture")) }
                    val sharedDependencies by configurations.creating {
                        extendsFrom(configurations.getByName("testImplementation"))
                    }
                    configurations.named("compileClasspath") { extendsFrom(sharedDependencies) }
                """,
            ),
        )
        val task = ":apps:desktop:koreCheckModules"
        val diagnostic = "Kore (:apps:desktop): compileClasspath → :features:notes:fixture."
        val first = runner(fixture, task, "--configuration-cache").buildAndFail()
        assertContains(first.output, diagnostic)
        val second = runner(fixture, task, "--configuration-cache").buildAndFail()
        assertContains(second.output, "Reusing configuration cache.")
        assertContains(second.output, diagnostic)
    }

    @Test
    fun givenTargetNamedWithTest_whenCheckingMainCompilation_thenRejectsFixtures() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            group = "com.ejemplo.capas"
            kore { layer(com.keltam.kore.gradle.KoreLayer.App) }
            kotlin {
                jvm("desktopTestTarget")
                sourceSets.named("desktopTestTargetMain") {
                    dependencies { implementation(project(":features:notes:fixture")) }
                }
            }
            """,
        )
        fixture.resolve("settings.gradle.kts").appendText("\ninclude(\":features:notes:fixture\")\n")
        fixture.resolve("features/notes/fixture").mkdirs()
        val result = runner(fixture, ":consumer:koreCheckModules").buildAndFail()
        assertContains(
            result.output,
            "Kore (:consumer): desktopTestTargetCompileClasspath → :features:notes:fixture. " +
                "fixture solo se admite en configuraciones de test.",
        )
    }

    @Test
    fun givenForbiddenDependency_whenChangingMode_thenWarnReportsAndOffSkips() {
        val fixture = layeredFixture(
            extra = mapOf(
                ":features:notes:ui" to """
                    kore { moduleCheck = com.keltam.kore.gradle.KoreModuleCheck.Warn }
                    dependencies { testImplementation(project(":features:about:ui")) }
                """,
                ":features:notes:data" to """
                    kore { moduleCheck = com.keltam.kore.gradle.KoreModuleCheck.Off }
                    dependencies { implementation(project(":features:about:data")) }
                """,
            ),
        )
        val warnTask = ":features:notes:ui:koreCheckModules"
        val result = runner(
            fixture,
            warnTask,
            ":features:notes:data:koreCheckModules",
            "--configuration-cache",
        ).build()
        assertEquals(TaskOutcome.SUCCESS, result.task(warnTask)?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task(":features:notes:data:koreCheckModules")?.outcome)
        assertContains(result.output, "testImplementation → :features:about:ui. Una feature no puede")
        assertFalse("implementation → :features:about:data" in result.output)
    }

    @Test
    fun givenLayerOverrides_whenConfiguringDependencies_thenResolvesTargetKspAndCompose() {
        val diagnostics = diagnostics("implementation", "ksp", "testImplementation")
        val fixture = layeredFixture(
            extra = mapOf(
                ":features:notes:domain" to diagnostics,
                ":features:notes:data" to "kore {\n    networking()\n}\n$diagnostics",
                ":features:notes:ui" to diagnostics,
                ":navigation:routes" to diagnostics,
                ":apps:desktop" to diagnostics,
                ":features:about:data" to """
                    kore {
                        layer(com.keltam.kore.gradle.KoreLayer.Domain)
                        feature("notes")
                    }
                    $diagnostics
                """,
                ":features:notes:fixture" to """
                    dependencies { implementation(project(":features:about:data")) }
                    $diagnostics
                """,
                ":core:http" to "kore { compose(); testing() }\n$diagnostics",
            ),
            omitDependencies = setOf(":features:about:data"),
        )
        val domain = runner(fixture, ":features:notes:domain:diagnose").build()
        assertContains(
            domain.output,
            "runtime=${coordinate(
                "kore-annotations",
            )},${coordinate("kore-output")},${coordinate("kore-sync")},io.insert-koin:koin-core:",
        )
        assertFalse(domain.output.lineSequence().any { it.startsWith("runtime=") && coordinate("kore") in it })
        assertContains(domain.output, "processors=${coordinate("kore-compiler")}")
        assertContains(domain.output, "kore.app=false")

        val data = runner(fixture, ":features:notes:data:diagnose").build()
        assertContains(
            data.output,
            "runtime=:core:http,:features:notes:domain,${coordinate(
                "kore-networking",
            )},${coordinate("kore-output")},${coordinate("kore-sync")},${coordinate("kore")}",
        )
        assertContains(data.output, "processors=${coordinate("kore-compiler")}")

        val ui = runner(fixture, ":features:notes:ui:diagnose").build()
        assertContains(
            ui.output,
            "${coordinate(
                "kore-compose",
            )},${coordinate(
                "kore-navigation",
            )},${coordinate("kore-output")},${coordinate("kore-sync")},${coordinate("kore")}",
        )
        assertContains(ui.output, "kore.app=false")

        val app = runner(fixture, ":apps:desktop:diagnose", ":apps:desktop:generateKoreStart").build()
        assertContains(
            app.output,
            "${coordinate(
                "kore-compose",
            )},${coordinate(
                "kore-navigation",
            )},${coordinate("kore-output")},${coordinate("kore-sync")},${coordinate("kore")}",
        )
        assertContains(app.output, "kore.app=true")
        assertContains(app.output, "kore.start=false")
        assertEquals(TaskOutcome.SUCCESS, app.task(":apps:desktop:generateKoreStart")?.outcome)

        val override = runner(
            fixture,
            ":features:about:data:diagnose",
            ":features:notes:fixture:diagnose",
            ":features:notes:fixture:koreCheckModules",
        ).build()
        assertContains(
            override.output,
            "runtime=${coordinate(
                "kore-annotations",
            )},${coordinate("kore-output")},${coordinate("kore-sync")},io.insert-koin:koin-core:",
        )
        assertContains(
            override.output,
            "runtime=:features:about:data,:features:notes:domain,${coordinate(
                "kore-output",
            )},${coordinate("kore-sync")},${coordinate("kore")}",
        )
        assertEquals(TaskOutcome.SUCCESS, override.task(":features:notes:fixture:koreCheckModules")?.outcome)

        val navigation = runner(fixture, ":navigation:routes:diagnose").build()
        assertContains(
            navigation.output,
            "${coordinate("kore-annotations")},${coordinate("kore-sync")},io.insert-koin:koin-core:",
        )
        val navigationRuntime = navigation.output.lineSequence().single { it.startsWith("runtime=") }
        assertFalse(coordinate("kore") in navigationRuntime)
        assertFalse(coordinate("kore-output") in navigationRuntime)

        val core = runner(fixture, ":core:http:diagnose").build()
        assertContains(
            core.output,
            "runtime=${coordinate(
                "kore-compose",
            )},${coordinate("kore-output")},${coordinate("kore-sync")},${coordinate("kore")}",
        )
        assertContains(core.output, "tests=${coordinate("kore-test")}")
    }

    @Test
    fun givenKmpTarget_whenConfiguringJvmFixture_thenUsesDeclaredLayerAndFeature() {
        val target = ":features:about:data"
        val fixture = layeredFixture(
            extra = mapOf(
                ":features:notes:fixture" to """
                    dependencies { implementation(project("$target")) }
                """,
            ),
        )
        val targetScript = fixture.moduleScript(target)
        targetScript.writeText(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            kotlin { jvm() }
            kore { layer(com.keltam.kore.gradle.KoreLayer.Domain) }
            """.trimIndent(),
        )
        val task = ":features:notes:fixture:koreCheckModules"
        val failure = runner(fixture, task).buildAndFail()
        assertContains(failure.output, "implementation → $target. fixture solo puede depender")

        targetScript.appendText("\nkore { feature(\"notes\") }\n")
        val success = runner(fixture, task).build()
        assertEquals(TaskOutcome.SUCCESS, success.task(task)?.outcome)
    }

    @Test
    fun givenConfigurationOnDemand_whenRunningCheck_thenValidatesModule() {
        val fixture = layeredFixture(
            extra = mapOf(
                ":features:notes:ui" to """
                    dependencies { implementation(project(":features:about:data")) }
                """,
            ),
        )
        fixture.resolve("gradle.properties").appendText("org.gradle.configureondemand=true\n")

        val result = runner(fixture, ":features:notes:ui:check").buildAndFail()
        assertEquals(TaskOutcome.FAILED, result.task(":features:notes:ui:koreCheckModules")?.outcome)
        val report = fixture.resolve("features/notes/ui/build/reports/kore/modules.txt")
        assertContains(report.readText(), "implementation → :features:about:data. Una feature no puede")
    }

    @Test
    fun givenExplicitAppOutsideApps_whenCheckingProduction_thenRejectsFixtures() {
        val fixture = layeredFixture()
        fixture.resolve("settings.gradle.kts").appendText("\ninclude(\":composeApp\")\n")
        fixture.moduleScript(":composeApp").apply {
            parentFile.mkdirs()
            writeText(fixture.moduleScript(":features:notes:domain").readText())
            appendText(
                """
                kore { app() }
                dependencies { implementation(project(":features:notes:fixture")) }
                """.trimIndent(),
            )
        }

        val result = runner(fixture, ":composeApp:check").buildAndFail()
        assertEquals(TaskOutcome.FAILED, result.task(":composeApp:koreCheckModules")?.outcome)
        assertContains(
            result.output,
            "Kore (:composeApp): compileClasspath → :features:notes:fixture. " +
                "fixture solo se admite en configuraciones de test.",
        )
    }

    @Test
    fun givenCustomFeaturePath_whenLayerIsMissing_thenWarns() {
        val fixture = jvmAppFixture()
        fixture.moduleScript(":consumer").appendText("\nkore { feature(\"notes\") }\n")

        val result = runner(fixture, ":consumer:tasks", "--all").build()
        assertContains(result.output, "Kore (:consumer): feature(...) requiere layer(...)")
        assertFalse("koreCheckModules" in result.output)
    }

    @Test
    fun givenApplicationInFeaturePath_whenCheckingModules_thenRequiresAppLayer() {
        val fixture = layeredFixture()
        val script = fixture.moduleScript(":features:notes:ui")
        script.writeText(script.readText().replace("plugins {", "plugins {\n    application"))

        val failure = runner(fixture, ":features:notes:ui:help").buildAndFail()
        assertContains(failure.output, "Declara kore { app() } o mueve el módulo a :apps:<nombre>.")

        script.appendText("\nkore { app() }\n")
        val success = runner(fixture, ":features:notes:ui:check").build()
        assertEquals(TaskOutcome.SUCCESS, success.task(":features:notes:ui:koreCheckModules")?.outcome)
    }
}
