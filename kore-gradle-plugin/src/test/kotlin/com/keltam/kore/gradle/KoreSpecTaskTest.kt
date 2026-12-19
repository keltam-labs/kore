package com.keltam.kore.gradle

import org.gradle.testkit.runner.TaskOutcome
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal class KoreSpecTaskTest : KorePluginTestKit() {
    @Test
    fun givenAppWithoutJvmTarget_whenExportingSpec_thenReportsMissingTarget() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.multiplatform") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            kotlin { js { browser() } }
            kore { app(); packageName.set("com.ejemplo.web") }
            """,
        )
        val result = runner(fixture, ":consumer:koreSpec", "-q").build()
        assertContains(result.output, "kore-spec: sin-jvm")
    }

    @Test
    fun givenKspSpec_whenExporting_thenCompilesExporterAndWritesSpecWithoutStartingApp() {
        val fixture = jvmAppFixture(withKoreBuild = true)
        fixture.moduleScript(":consumer").appendText(
            "\nkotlin { explicitApi() }\n" +
                "layout.buildDirectory.set(layout.projectDirectory.dir(\"salida de prueba\"))\n",
        )
        fixture.writeJvmSource(
            ":consumer",
            "Main.kt",
            """
            package com.ejemplo.start

            public fun main(): Unit {
                error(message = "koreSpec no ejecuta el main de la app")
            }
            """,
        )
        val result = runner(fixture, ":consumer:koreSpec", "-q", "--no-configuration-cache").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:compileKoreSpecMain")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:koreSpec")?.outcome)
        val specFile = fixture.resolve("consumer/salida de prueba/kore/kore-spec.json")
        val expectedLine = "kore-spec: ${specFile.canonicalPath}"
        assertContains(result.output.lineSequence().toList(), expectedLine)
        val spec = specFile.readText()
        assertContains(spec, "\"schemaVersion\":4")
        assertContains(spec, "\"id\":\":consumer\"")
        assertTrue(spec.trim().startsWith("{") && spec.trim().endsWith("}"))

        val repeated = runner(fixture, ":consumer:koreSpec", "-q", "--no-configuration-cache").build()
        assertEquals(TaskOutcome.UP_TO_DATE, repeated.task(":consumer:exportKoreSpec")?.outcome)
        assertContains(repeated.output.lineSequence().toList(), expectedLine)
    }
}
