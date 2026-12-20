package com.keltam.kore.gradle

import org.gradle.testkit.runner.TaskOutcome
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

internal class KoreDesignCheckTest : KorePluginTestKit() {
    @Test
    fun givenDesignModules_whenConfiguringKsp_thenPassesLayerAndMode() {
        val fixture = layeredFixture()
        fixture.addDesignModule(":core:design")
        fixture.addDesignModule(":brand", "kore { design() }")
        val checks = diagnostics("implementation", "ksp", "testImplementation")
        fixture.moduleScript(":core:design").appendText("\n$checks\n")
        fixture.moduleScript(":brand").appendText("\n$checks\n")
        val ui = fixture.moduleScript(":features:notes:ui")
        ui.appendText("\n$checks\n")
        val result = runner(fixture, ":core:design:diagnose", ":brand:diagnose", ":features:notes:ui:diagnose").build()
        assertEquals(2, result.output.lineSequence().count { it == "kore.layer=design" })
        assertEquals(3, result.output.lineSequence().count { it == "kore.design=true" })
        assertContains(result.output, "kore.layer=ui")
        assertContains(result.output, "kore.designCheck=strict")

        ui.appendText("\nkore { designCheck = com.keltam.kore.gradle.KoreModuleCheck.Warn }\n")
        assertContains(runner(fixture, ":features:notes:ui:diagnose").build().output, "kore.designCheck=warn")
        ui.appendText("\nkore { designCheck = com.keltam.kore.gradle.KoreModuleCheck.Off }\n")
        assertContains(runner(fixture, ":features:notes:ui:diagnose").build().output, "kore.designCheck=off")
    }

    @Test
    fun givenEvaluatedCustomDesignProject_whenCheckingUi_thenDiscoversItWithoutGradleProperty() {
        val fixture = layeredFixture()
        fixture.addDesignModule(":brand", "kore { design() }")
        val ui = ":features:notes:ui"
        fixture.moduleScript(ui).appendText("\n${diagnostics("implementation", "ksp", "testImplementation")}\n")

        val result = runner(fixture, "$ui:diagnose", "--no-configure-on-demand", "--no-configuration-cache").build()

        assertContains(result.output, "kore.design=true")
    }

    @Test
    fun givenOnlyListedDesignProject_whenCompilingIt_thenChecksComponentDeclarations() {
        val fixture = layeredFixture(withKoreBuild = true)
        fixture.resolve("build.gradle.kts").writeText("allprojects { repositories { google(); mavenCentral() } }")
        fixture.addDesignModule(":brand")
        fixture.resolve("gradle.properties").appendText("kore.designModules=:brand\n")
        fixture.addMainSource(
            ":brand",
            "Composable.kt",
            "package androidx.compose.runtime\nannotation class Composable",
        )
        fixture.addMainSource(
            ":brand",
            "Badge.kt",
            """
            import androidx.compose.runtime.Composable
            data class BadgeColors(val text: Int)
            @Composable fun Badge(colors: BadgeColors) = Unit
            """.trimIndent(),
        )

        val result = runner(fixture, ":brand:compileKotlin").buildAndFail()

        assertContains(result.output, "Badge.kt:2 BadgeColors requires @Immutable")
    }

    @Test
    fun givenConventionalDesignPath_whenOverridingLayerAndDisablingDesignCheck_thenUsesCoreRules() {
        val fixture = layeredFixture()
        fixture.addDesignModule(
            ":core:design",
            """
            kore {
                layer(com.keltam.kore.gradle.KoreLayer.Core)
                designCheck = com.keltam.kore.gradle.KoreModuleCheck.Off
            }
            """.trimIndent(),
        )
        fixture.addImplementation(":core:http", ":core:design")
        fixture
            .moduleScript(
                ":core:design",
            ).appendText("\n${diagnostics("implementation", "ksp", "testImplementation")}\n")

        val result = runner(fixture, ":core:design:diagnose", ":core:http:koreCheckModules").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":core:http:koreCheckModules")?.outcome)
        assertContains(result.output, "kore.layer=core")
        assertContains(result.output, "kore.designCheck=off")
        assertFalse("kore.design=true" in result.output)
    }

    @Test
    fun givenCustomDesignPath_whenConfiguringOnlyUi_thenActivatesDesignCheck() {
        val fixture = layeredFixture()
        fixture.addDesignModule(":brand", "kore { design() }; error(\"No debe configurarse :brand\")")
        fixture.resolve("gradle.properties").appendText("kore.designModules=:brand\n")
        val ui = fixture.moduleScript(":features:notes:ui")
        ui.appendText("\n${diagnostics("implementation", "ksp", "testImplementation")}\n")
        val result = runner(
            fixture,
            ":features:notes:ui:diagnose",
            "--configure-on-demand",
            "--no-configuration-cache",
        ).build()
        assertContains(result.output, "kore.design=true")
    }

    @Test
    fun givenAndroidHostWithoutKsp_whenCheckingDesign_thenRespectsWarnStrictAndOff() {
        val message = "el design system requiere KSP"
        for (mode in listOf("Warn", "Strict", "Off")) {
            val fixture = androidFixture(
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
                kore {
                    androidHost("com.ejemplo.shared")
                    designCheck = com.keltam.kore.gradle.KoreModuleCheck.$mode
                }
                tasks.register("assertNoKsp") {
                    val hasKsp = pluginManager.hasPlugin("com.google.devtools.ksp")
                    doLast { check(!hasKsp) }
                }
                """,
            )
            fixture.resolve("core/design").mkdirs()
            fixture.resolve("settings.gradle.kts").appendText("\ninclude(\":core:design\")\n")
            val build = runner(fixture, ":consumer:assertNoKsp", "--configure-on-demand", "--no-configuration-cache")
            val result = if (mode == "Strict") build.buildAndFail() else build.build()
            if (mode == "Off") {
                assertFalse(message in result.output)
            } else {
                assertContains(result.output, message)
            }
            if (mode != "Strict") {
                assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:assertNoKsp")?.outcome)
            }
        }
    }

    @Test
    fun givenAllowedDesignDependencies_whenCheckingModules_thenAcceptsThem() {
        val fixture = layeredFixture()
        fixture.addDesignModule(":core:design")
        fixture.addDesignModule(":brands", "kore { design() }")
        fixture.resolve("settings.gradle.kts").appendText("\ninclude(\":bom\")\n")
        fixture.moduleScript(":bom").apply {
            parentFile.mkdirs()
            writeText("plugins { `java-platform` }")
        }
        fixture
            .moduleScript(
                ":core:design",
            ).appendText("\ndependencies { implementation(platform(project(\":bom\"))) }\n")
        val edges = mapOf(
            ":features:notes:ui" to listOf(":core:design"),
            ":apps:desktop" to listOf(":core:design"),
            ":navigation:routes" to listOf(":core:design"),
            ":core:design" to listOf(":core:http", ":brands", ":consumer"),
        )
        edges.forEach { (source, targets) ->
            targets.forEach { fixture.addImplementation(source, it) }
        }
        val tasks = edges.keys.map { "$it:koreCheckModules" }
        val result = runner(fixture, tasks.first(), *tasks.drop(1).toTypedArray()).build()
        tasks.forEach { assertEquals(TaskOutcome.SUCCESS, result.task(it)?.outcome) }
    }

    @Test
    fun givenForbiddenDesignDependencies_whenCheckingModules_thenRejectsThem() {
        val fixture = layeredFixture()
        fixture.addDesignModule(":core:design")
        val forbiddenConsumers = listOf(
            ":features:notes:domain",
            ":features:notes:data",
            ":features:notes:fixture",
            ":core:http",
        )
        val forbiddenTargets = forbiddenConsumers.take(3) + listOf(
            ":features:notes:ui",
            ":apps:desktop",
            ":navigation:routes",
        )
        forbiddenConsumers.forEach { fixture.addImplementation(it, ":core:design") }
        forbiddenTargets.forEach { fixture.addImplementation(":core:design", it) }
        val sources = forbiddenConsumers + ":core:design"
        sources.forEach { source ->
            fixture.moduleScript(source).appendText(
                "\nkore { moduleCheck = com.keltam.kore.gradle.KoreModuleCheck.Warn }\n",
            )
        }
        val tasks = sources.map { "$it:koreCheckModules" }
        val result = runner(fixture, tasks.first(), *tasks.drop(1).toTypedArray()).build()
        for (source in forbiddenConsumers) {
            assertContains(result.output, "Kore ($source): implementation → :core:design.")
            val layer = if (source == ":core:http") "core" else source.substringAfterLast(':')
            assertContains(result.output, "$layer no puede depender de design.")
        }
        for (target in forbiddenTargets) {
            assertContains(result.output, "Kore (:core:design): implementation → $target. design solo puede depender")
        }
    }

    @Test
    fun givenUiDependingOnData_whenCheckingModules_thenListsDesignAsAllowed() {
        val fixture = layeredFixture()
        val ui = ":features:notes:ui"
        fixture.addImplementation(ui, ":features:notes:data")

        val result = runner(fixture, "$ui:koreCheckModules").buildAndFail()

        assertContains(result.output, "ui solo puede depender de domain, core, navigation y design.")
    }

    @Test
    fun givenKmpDesignCheck_whenCompilingDesktop_thenChecksOnlyCommonMain() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            repositories { google(); mavenCentral() }
            group = "com.ejemplo.kmp"
            kotlin {
                jvm("desktop")
                js { nodejs() }
                sourceSets.getByName("commonMain").dependencies {
                    implementation("org.jetbrains.compose.ui:ui:$composeVersion")
                }
            }
            kore { app() }
            """,
            withKoreBuild = true,
        )
        fixture.resolve("core/design").mkdirs()
        fixture.resolve("settings.gradle.kts").appendText("\ninclude(\":core:design\")\n")
        val consumer = fixture.moduleScript(":consumer").parentFile
        val common = consumer.resolve("src/commonMain/kotlin/Shared.kt")
        val desktop = consumer.resolve("src/desktopMain/kotlin/Desktop.kt")
        val importColor = "import androidx.compose.ui.graphics.Color"
        common.parentFile.mkdirs()
        desktop.parentFile.mkdirs()
        common.writeText("$importColor\nval sharedInk = Color.Black")
        desktop.writeText("$importColor\nval desktopInk = Color.White")

        val task = ":consumer:compileKotlinDesktop"
        val invalid = runner(fixture, task).buildAndFail()
        assertContains(invalid.output, "Shared.kt:2 Color.Black hardcodes a color")
        assertFalse("Color.White hardcodes a color" in invalid.output, invalid.output)

        common.writeText("$importColor\nval sharedInk = Color.Transparent")
        val valid = runner(fixture, task).build()
        assertEquals(TaskOutcome.SUCCESS, valid.task(task)?.outcome)
    }

    @Test
    fun givenThemeRolesAndLiteralColors_whenCompilingUi_thenRespectsDesignMode() {
        val fixture = layeredFixture(withKoreBuild = true)
        fixture.resolve("build.gradle.kts").writeText("allprojects { repositories { google(); mavenCentral() } }")
        fixture.addDesignModule(":core:design")
        fixture.moduleScript(":core:design").appendText(
            """dependencies { implementation("org.jetbrains.compose.ui:ui:$composeVersion") }""" + "\n",
        )
        fixture.addMainSource(
            ":core:design",
            "Theme.kt",
            """
            package example.design
            import androidx.compose.ui.graphics.Color
            object DemoTheme { val colors = Colors() }
            class Colors { val textPrimary = Color.Black }
            """.trimIndent(),
        )
        val good = ":features:notes:ui"
        val bad = ":features:about:ui"
        fixture.addImplementation(good, ":core:design")
        fixture.addImplementation(bad, ":core:design")
        fixture.addMainSource(
            good,
            "Screen.kt",
            "import example.design.DemoTheme\nval ink = DemoTheme.colors.textPrimary",
        )
        fixture.addMainSource(bad, "Screen.kt", "import androidx.compose.ui.graphics.Color\nval ink = Color.Black")

        val notesDomain = ":features:notes:domain"
        val aboutDomain = ":features:about:domain"
        fixture.addMainSource(notesDomain, "Note.kt", "package example.notes\nclass Note")
        fixture.addMainSource(
            aboutDomain,
            "About.kt",
            """
            package example.about
            import example.notes.Note
            class About(val note: Note)
            """.trimIndent(),
        )

        val valid = runner(
            fixture,
            "$good:compileKotlin",
            "$aboutDomain:compileKotlin",
            "--no-configuration-cache",
        ).build()
        assertEquals(TaskOutcome.SUCCESS, valid.task("$good:compileKotlin")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, valid.task("$aboutDomain:compileKotlin")?.outcome)
        val invalid = runner(fixture, "$bad:compileKotlin").buildAndFail()
        assertContains(invalid.output, "Screen.kt:2 Color.Black hardcodes a color")

        val script = fixture.moduleScript(bad)
        script.appendText("\nkore { designCheck = com.keltam.kore.gradle.KoreModuleCheck.Warn }\n")
        val warn = runner(fixture, "$bad:compileKotlin").build()
        assertContains(warn.output, "Screen.kt:2 Color.Black hardcodes a color")

        script.appendText("\nkore { designCheck = com.keltam.kore.gradle.KoreModuleCheck.Off }\n")
        val off = runner(fixture, "$bad:compileKotlin").build()
        assertFalse("Color.Black hardcodes a color" in off.output)
    }
}
