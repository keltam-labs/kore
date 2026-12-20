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
    fun checksKotlinAfterCleanAndReusesUnchangedInputs() {
        val project = jvmAppFixture(withKoreBuild = true)
        project.addMainSource(":consumer", "Example.kt", "package com.ejemplo.start\n\nval title = 42\n")
        val check = ":consumer:spotlessCheck"
        val task = ":consumer:spotlessKotlin"
        val clean = runner(project, ":consumer:clean", check, "--no-build-cache", "--configuration-cache")
        assertEquals(TaskOutcome.SUCCESS, clean.build().task(task)?.outcome)
        val reused = clean.build()
        assertContains(reused.output, "Reusing configuration cache.")
        assertEquals(TaskOutcome.SUCCESS, reused.task(task)?.outcome)

        // Reconfigurar en cada ejecución para detectar rutas temporales aunque la caché oculte el cambio.
        repeat(2) {
            val result = runner(project, check, "--no-build-cache", "--no-configuration-cache").build()
            assertEquals(TaskOutcome.UP_TO_DATE, result.task(task)?.outcome)
        }
    }

    @Test
    fun enforcesKotlinInCheckByDefault() {
        val project = jvmAppFixture(withKoreBuild = true)
        val result = runner(project, ":consumer:check", "--dry-run").build()
        assertContains(result.output, ":consumer:spotlessKotlinCheck SKIPPED")
    }

    @Test
    fun canDisableKotlinFormattingWithoutRemovingOtherFormats() {
        val project = jvmAppFixture(withKoreBuild = true)
        val script = project.moduleScript(":consumer")
        script.appendText(
            """
            apply(plugin = "com.diffplug.spotless")
            configure<com.diffplug.gradle.spotless.SpotlessExtension> {
                format("misc") {
                    target("*.md")
                    trimTrailingWhitespace()
                }
            }
            """.trimIndent().let {
                "\n$it\n"
            },
        )
        val enabled = runner(project, ":consumer:check", "--dry-run").build()
        assertContains(enabled.output, ":consumer:spotlessKotlinCheck SKIPPED")
        script.appendText("\nkore { formatting = false }\n")
        val disabled = runner(project, ":consumer:tasks", "--all").build()
        assertContains(disabled.output, "spotlessMisc")
        assertFalse("spotlessKotlin" in disabled.output)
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
    fun rerunsSpotlessWhenOnlyNestedEditorConfigChanges() {
        val project = jvmAppFixture(withKoreBuild = true)
        project.writeJvmSource(
            ":consumer",
            "Example.kt",
            """
            package com.ejemplo.start

            fun example() {
                println(message = "Hola")
            }
            """,
        )
        val source = project.resolve("consumer/src/main/kotlin/Example.kt")
        source.appendText("\n")
        val config = source.resolveSibling(".editorconfig")
        val task = ":consumer:spotlessKotlin"
        config.writeText("root = true\n[*.kt]\nindent_size = 4\n")
        val first = runner(project, ":consumer:spotlessCheck", "--no-build-cache", "--no-watch-fs").build()
        assertEquals(TaskOutcome.SUCCESS, first.task(task)?.outcome)

        // Sin vigilancia de archivos: el daemon de TestKit puede no ver a tiempo un cambio hecho justo después del build.
        // Solo cambia el .editorconfig anidado: la tarea no puede quedar UP-TO-DATE. El resultado del formato depende
        // de la caché de .editorconfig de ktlint dentro del daemon, que no controla Kore.
        config.writeText("root = true\n[*.kt]\nindent_size = 2\n")
        val second = runner(project, ":consumer:spotlessKotlin", "--no-build-cache", "--no-watch-fs").build()
        assertEquals(TaskOutcome.SUCCESS, second.task(task)?.outcome)
    }

    @Test
    fun overlaysOnlyExplicitSettingsOnKoreDefaults() {
        val project = jvmAppFixture(withKoreBuild = true)
        val original = """
            package com.ejemplo.start

            class Example(val value: String)

            val example = Example(value = "Una cadena que supera el límite corto")
        """.trimIndent()

        // ktlint comparte la caché de EditorConfig por ruta incluso entre motores del mismo daemon.
        val root = project.resolve("consumer/src/main/kotlin")

        fun source(
            directory: String,
            config: String,
        ) = root.resolve(directory).run {
            mkdirs()
            resolve(".editorconfig").writeText("root = true\n$config")
            resolve("Example.kt").apply { writeText(original) }
        }
        val charset = "[*]\ncharset = utf-8\n"
        val defaults = source("defaults", "")
        val unrelated = source("charset", charset)
        val limited = source("limited", charset + "[*.kt]\nmax_line_length = 60\nktlint_standard_indent = enabled\n")

        runner(project, ":consumer:spotlessApply").build()

        val baseline = defaults.readText()
        assertContains(baseline, "class Example(\n    val value: String,")
        assertContains(baseline, "Example(value =")
        assertEquals(baseline, unrelated.readText())
        val shorter = limited.readText()
        assertFalse("val example = Example(value =" in shorter)
        assertFalse(shorter.lines().any { it.length > 60 })
        assertContains(shorter, "class Example(\n    val value: String,")
    }

    @Test
    fun keepsKotlinFormatDeclaredAfterKore() {
        val project = jvmAppFixture(withKoreBuild = true)
        project.resolve(".editorconfig").writeText("root = true\n")
        val script = project.moduleScript(":consumer")
        script.appendText(
            """
            apply(plugin = "com.diffplug.spotless")
            configure<com.diffplug.gradle.spotless.SpotlessExtension> {
                kotlin {
                    target("src/**/*.kt")
                    // ktlint_official también parte la firma con un parámetro por defecto.
                    val threshold =
                        "ktlint_class_signature_rule_force_multiline_when_parameter_count_greater_or_equal_than"
                    ktlint().editorConfigOverride(mapOf(threshold to "2"))
                }
            }
            """.trimIndent().let {
                "\n$it\n"
            },
        )
        project.writeJvmSource(":consumer", "Example.kt", "class Example( val value:Int )")
        runner(project, ":consumer:spotlessApply", "--configuration-cache").build()
        val source = project.resolve("consumer/src/main/kotlin/Example.kt")
        assertEquals("class Example(val value: Int)", source.readText().trim())
    }

    @Test
    fun migratesAndroidKotlinAndJavaDirectories() {
        val project = androidFixture(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$kotlinVersion" apply false
                id("com.android.application") version "$agpVersion"
                id("com.keltam.kore") version "$koreVersion" apply false
            }
            // Solo E3, como en los módulos internos de Kore. Esta prueba no necesita arranque ni KSP.
            apply<com.keltam.kore.gradle.NamedArgumentsPlugin>()
            android {
                ${androidSdkConfig(
                "com.ejemplo.android",
                app = true,
            )}
                sourceSets.getByName("main").kotlin.srcDir("custom")
                sourceSets.getByName("debug").java.srcDir("debugJava")
            }
            androidComponents.onVariants { variant ->
                variant.sources.kotlin?.addStaticSourceDirectory("variantKotlin")
            }
            repositories {
                google()
                mavenCentral()
            }
            """,
            withKoreBuild = true,
        )
        val main = project.resolve("consumer/src/main")
        main.mkdirs()
        main.resolve("AndroidManifest.xml").writeText("<manifest><application /></manifest>")
        // La misma declaración en debug y release fallaría si se mezclaran las variantes.
        val directories = listOf("custom", "debugJava", "variantKotlin", "src/debug/java", "src/release/java")
        val sources = directories.map { directory ->
            val name = directory.substringAfterLast('/')
            project.resolve("consumer/$directory/Example.kt").apply {
                parentFile.mkdirs()
                writeText("package com.ejemplo.$name\nfun label(value: Int) = value\nval title = label(42)")
            }
        }
        val result = runner(project, ":consumer:koreNameArguments", "--configuration-cache").build()
        for (variant in listOf("Debug", "Release")) {
            assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:compile${variant}Kotlin")?.outcome)
        }
        val module = project.resolve("consumer")
        val reported = module.resolve("build/kore/named-arguments.tsv").readLines().map {
            module.resolve(it.substringBefore('\t')).canonicalFile
        }
        sources.forEach { source ->
            assertContains(reported, source.canonicalFile)
            assertContains(source.readText(), "label(value = 42)")
        }
    }

    @Test
    fun migratesJavaDirectoryOnceWithKotlinAndroid() {
        val project = androidFixture(
            """
            plugins {
                id("org.jetbrains.kotlin.android") version "$kotlinVersion"
                id("com.android.application") version "$agpVersion"
                id("com.keltam.kore") version "$koreVersion" apply false
            }
            apply<com.keltam.kore.gradle.NamedArgumentsPlugin>()
            android {
                ${androidSdkConfig(
                "com.ejemplo.android",
                app = true,
            )}
                compileOptions {
                    sourceCompatibility = JavaVersion.VERSION_17
                    targetCompatibility = JavaVersion.VERSION_17
                }
            }
            // Una sola variante para poder contar las filas de main en el informe de FIR.
            androidComponents.beforeVariants(androidComponents.selector().withBuildType("release")) {
                it.enable = false
            }
            repositories {
                google()
                mavenCentral()
            }
            """,
            withKoreBuild = true,
        )
        project.resolve("gradle.properties").appendText("android.builtInKotlin=false\nandroid.newDsl=false\n")
        val module = project.resolve("consumer")
        val source = module.resolve("src/main/java/Example.kt")
        source.parentFile.mkdirs()
        module.resolve("src/main/AndroidManifest.xml").writeText("<manifest><application /></manifest>")
        source.writeText("package com.ejemplo.android\nfun label(value: Int) = value\nval title = label(42)\n")

        val result = runner(project, ":consumer:koreNameArguments", "--configuration-cache").build()

        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:compileDebugKotlin")?.outcome)
        assertContains(source.readText(), "label(value = 42)")
        val rows = module.resolve("build/kore/named-arguments.tsv").readLines()
        assertEquals(1, rows.count { module.resolve(it.substringBefore('\t')).canonicalFile == source.canonicalFile })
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
        val result = runner(project, ":consumer:help").build()
        assertContains(result.output, "Kotlin integrado de AGP")
        assertContains(result.output, "id(\"org.jetbrains.kotlin.jvm\") version \"$kotlinVersion\" apply false")
    }

    @Test
    fun warnsOnceAndSkipsE3ForAnotherKotlinMinor() {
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
        project.resolve("settings.gradle.kts").appendText("\ninclude(\":other\")\n")
        project.moduleScript(":consumer").copyTo(project.moduleScript(":other"))
        project.writeJvmSource(":consumer", "Example.kt", "fun example() = println(42)")
        val compiled = runner(project, ":consumer:compileKotlin", ":other:help", "--parallel").build()
        val warning = "[Kore] E3 desactivado: requiere Kotlin 2.5.x, el proyecto usa 2.4.21."
        assertEquals(1, compiled.output.split(warning).size - 1)
        assertEquals(TaskOutcome.SUCCESS, compiled.task(":consumer:compileKotlin")?.outcome)
        project.moduleScript(":consumer").appendText("\nkore { namedArguments = false }\n")
        project.moduleScript(":other").appendText("\nkore { namedArguments = false }\n")
        assertFalse(warning in runner(project, ":consumer:help").build().output)
        val failed = runner(project, ":consumer:koreNameArguments").buildAndFail()
        assertContains(failed.output, "[Kore] La migración koreNameArguments requiere Kotlin 2.5.x")
        assertFalse("namedArguments = false" in failed.output)
    }
}
