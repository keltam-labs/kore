package com.keltam.kore.gradle

import org.gradle.testkit.runner.TaskOutcome
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

internal class KoreStyleTest : KorePluginTestKit() {
    private fun example() = jvmAppFixture(withKoreBuild = true).apply {
        writeJvmSource(
            ":consumer",
            "Example.kt",
            """
            package com.ejemplo.start

            fun label(value: Int) = value.toString()
            val title = label(42)
            """,
        )
    }

    @Test
    fun enforcesE3ByDefaultAndMigratesBeforeRecompiling() {
        val project = example()
        val source = project.resolve("consumer/src/main/kotlin/Example.kt")
        val original = source.readText()
        val failed = runner(project, ":consumer:compileKotlin").buildAndFail()
        assertContains(failed.output, "[Kore] E3: nombra el argumento: `value = …`")
        assertEquals(original, source.readText())
        runner(project, ":consumer:koreNameArguments", "--configuration-cache").build()
        val migrated = original.replace("label(42)", "label(value = 42)")
        assertEquals(migrated, source.readText())
        val migration = runner(project, ":consumer:koreNameArguments", "--configuration-cache").build()
        assertContains(migration.output, "Reusing configuration cache.")
        assertEquals(migrated, source.readText())
        runner(project, ":consumer:compileKotlin", "--configuration-cache").build()
        val compile = runner(project, ":consumer:compileKotlin", "--configuration-cache").build()
        assertContains(compile.output, "Reusing configuration cache.")
    }

    @Test
    fun canDisableE3PerModule() {
        val project = example()
        project.moduleScript(":consumer").appendText("\nkore { namedArguments = false }\n")
        runner(project, ":consumer:compileKotlin").build()
        val source = project.resolve("consumer/src/main/kotlin/Example.kt")
        assertContains(source.readText(), "label(42)")
        runner(project, ":consumer:koreNameArguments").build()
        assertContains(source.readText(), "label(value = 42)")
    }

    @Test
    fun unqualifiedMigrationFromSubprojectLeavesSiblingUntouched() {
        val project = example()
        project.resolve("settings.gradle.kts").appendText("\ninclude(\":other\", \":consumer:child\")\n")
        project.moduleScript(":consumer").copyTo(project.moduleScript(":other"))
        val consumer = project.resolve("consumer")
        val source = consumer.resolve("src/main/kotlin/Example.kt")
        val sibling = source.copyTo(project.resolve("other/src/main/kotlin/Example.kt"))
        project.moduleScript(":consumer").copyTo(project.moduleScript(":consumer:child"))
        val child = source.copyTo(consumer.resolve("child/src/main/kotlin/Example.kt"))
        val original = sibling.readBytes()

        val result = runner(consumer, "koreNameArguments", "--configuration-cache").build()

        assertContains(source.readText(), "label(value = 42)")
        assertContains(child.readText(), "label(value = 42)")
        assertContentEquals(original, sibling.readBytes())
        assertNull(result.task(":other:compileKotlin"))
    }

    @Test
    fun relativeMigrationSelectsOnlyTheNamedChild() {
        val project = example()
        project.resolve("settings.gradle.kts").appendText("\ninclude(\":consumer:child:leaf\")\n")
        val consumer = project.resolve("consumer")
        val source = consumer.resolve("src/main/kotlin/Example.kt")
        val original = source.readBytes()
        for (path in listOf(":consumer:child", ":consumer:child:leaf")) {
            project.moduleScript(":consumer").copyTo(project.moduleScript(path))
            project.writeJvmSource(path, "Example.kt", source.readText())
        }

        runner(consumer, "child:koreNameArguments").build()

        assertContentEquals(original, source.readBytes())
        assertContains(consumer.resolve("child/src/main/kotlin/Example.kt").readText(), "label(value = 42)")
        assertContentEquals(original, consumer.resolve("child/leaf/src/main/kotlin/Example.kt").readBytes())
    }

    @Test
    fun migratesSharedTestSourceOnceAcrossProjects() {
        val project = jvmAppFixture(withKoreBuild = true)
        project.resolve("settings.gradle.kts").appendText("\ninclude(\":other\")\n")
        val script = project.moduleScript(":consumer")
        script.appendText("\nkotlin.sourceSets.named(\"test\") { kotlin.srcDir(\"../shared\") }\n")
        script.copyTo(project.moduleScript(":other"))
        val shared = project.resolve("shared/Example.kt")
        shared.parentFile.mkdirs()
        shared.writeText("fun label(value: Int) = value.toString()\nval title = label(42)")
        runner(project, "koreNameArguments", "--parallel", "--configuration-cache").build()
        assertContains(shared.readText(), "label(value = 42)")
    }

    @Test
    fun respectsProjectEditorConfig() {
        val project = jvmAppFixture(withKoreBuild = true)
        project.resolve(".editorconfig").writeText(
            """
            root = true

            [*.kt]
            indent_style = space
            indent_size = 2
            ktlint_standard_function-naming = disabled
            """.trimIndent(),
        )
        project.writeJvmSource(
            ":consumer",
            "Example.kt",
            """
            package com.ejemplo.start

            fun Example() {
                println(message = "Hola")
            }
            """,
        )
        runner(project, ":consumer:spotlessApply").build()
        val source = project.resolve("consumer/src/main/kotlin/Example.kt")
        assertContains(source.readText(), "\n  println(message = \"Hola\")\n")
    }

    @Test
    fun suggestsKotlinPluginForAndroidBuiltInKotlin() {
        val project = androidFixture(
            """
            plugins {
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
            """,
        )
        val result = runner(project, ":consumer:help").buildAndFail()
        assertContains(result.output, "Kotlin integrado de AGP")
        assertContains(result.output, "id(\"org.jetbrains.kotlin.jvm\") version \"$kotlinVersion\" apply false")
    }

    @Test
    fun rejectsAnotherKotlinMinorAtConfigurationTime() {
        val project = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "2.4.21"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            repositories {
                google()
                mavenCentral()
            }
            """,
            withKoreBuild = true,
        )
        val result = runner(project, ":consumer:help").buildAndFail()
        assertContains(result.output, "[Kore] E3 requiere Kotlin 2.5.x. Versión actual: 2.4.21")
        assertContains(result.output, "kore { namedArguments = false }")
        project.moduleScript(":consumer").appendText("\nkore { namedArguments = false }\n")
        project.writeJvmSource(":consumer", "Example.kt", "fun example() = println(42)")
        val compiled = runner(project, ":consumer:compileKotlin").build()
        assertEquals(TaskOutcome.SUCCESS, compiled.task(":consumer:compileKotlin")?.outcome)
        val failed = runner(project, ":consumer:koreNameArguments").buildAndFail()
        assertContains(failed.output, "[Kore] La migración koreNameArguments requiere Kotlin 2.5.x")
        assertFalse("namedArguments = false" in failed.output)
    }
}
