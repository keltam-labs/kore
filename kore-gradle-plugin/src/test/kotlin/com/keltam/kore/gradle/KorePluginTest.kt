package com.keltam.kore.gradle

import org.gradle.testkit.runner.TaskOutcome
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

internal class KorePluginTest : KorePluginTestKit() {
    @Test
    fun givenJvmApplication_whenApplyingPlugin_thenInfersAppAndAppliesKspFromClasspath() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion" apply false
                id("com.keltam.kore") version "$koreVersion"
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
        val runtime = listOf(
            coordinate("kore"),
            coordinate("kore-compose"),
            coordinate("kore-output"),
            coordinate("kore-sync"),
        ).sorted().joinToString(",")
        assertContains(result.output, "runtime=$runtime")
        assertContains(result.output, "processors=${coordinate("kore-compiler")}")
        assertContains(result.output, "tests=${coordinate("kore-test")}")
        assertContains(result.output, "kore.moduleId=:consumer")
        assertContains(result.output, "kore.app=true")
        assertContains(result.output, "kore.start=false")
        assertContains(result.output, "kore.package=com.ejemplo.demo")
        assertContains(result.output, "kore.exclude=:feature:notes,:feature:about")
    }

    @Test
    fun givenJvmLibrary_whenConfiguringKsp_thenOmitsAppArgument() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            ${diagnostics("implementation", "ksp", "testImplementation")}
            """,
        )
        val result = runner(fixture, ":consumer:diagnose").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:diagnose")?.outcome)
        assertContains(result.output, "kore.moduleId=:consumer")
        assertFalse("kore.design=true" in result.output)
        assertContains(
            result.output,
            "runtime=${coordinate("kore-output")},${coordinate("kore-sync")},${coordinate("kore")}",
        )
        assertFalse(result.output.lineSequence().any { it.startsWith("kore.app=") || it.startsWith("kore.start=") })
        val tasks = runner(fixture, ":consumer:tasks", "--all").build()
        assertFalse("generateKoreStart" in tasks.output)
        assertFalse("koreCheckModules" in tasks.output)
    }

    @Test
    fun givenKmpWithKoreProject_whenApplyingPlugin_thenConfiguresCommonMainAndUsesMaven() {
        val fixture = fixture(
            """
            plugins {
                id("com.keltam.kore") version "$koreVersion"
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
                networking()
                testing()
            }
            ${diagnostics("commonMainImplementation", "kspCommonMainMetadata", "commonTestImplementation")}
            tasks.named("diagnose") {
                doLast {
                    val generated = layout.buildDirectory.dir("generated/ksp/metadata/commonMain/kotlin").get().asFile
                    check(generated in kotlin.sourceSets.getByName("commonMain").kotlin.srcDirs)
                }
            }
            """,
            withKoreProject = true,
        )
        val result = runner(fixture, ":consumer:diagnose").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:diagnose")?.outcome)
        val runtime = listOf(
            coordinate("kore"),
            coordinate("kore-networking"),
            coordinate("kore-output"),
            coordinate("kore-sync"),
        ).sorted().joinToString(",")
        assertContains(result.output, "runtime=$runtime")
        assertContains(result.output, "processors=${coordinate("kore-compiler")}")
        assertContains(result.output, "tests=${coordinate("kore-test")}")
        assertContains(result.output, "kore.moduleId=:consumer")
        assertContains(result.output, "kore.app=true")
        assertContains(result.output, "kore.package=com.ejemplo.kmp")
    }

    @Test
    fun givenAndroidAndDesktopOnly_whenRunningKsp_thenResolvesCommonMainDependencies() {
        val domain = ":features:notes:domain"
        val data = ":features:notes:data"
        val fixture = androidFixture(
            "",
            withKoreBuild = true,
        )
        fixture.resolve("gradle.properties").appendText("android.useAndroidX=true\n")
        fixture.resolve("settings.gradle.kts").appendText("\ninclude(\"$domain\", \"$data\")\n")

        for ((path, layer) in listOf(domain to "domain", data to "data")) {
            val script = fixture.moduleScript(path)
            script.parentFile.mkdirs()
            script.writeText(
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
                    jvmToolchain(17)
                    android {
                        ${androidSdkConfig("com.ejemplo.notes.$layer")}
                    }
                    jvm("desktop")
                }
                """.trimIndent(),
            )
        }
        fixture.moduleScript(data).appendText(
            "\nkotlin.sourceSets.getByName(\"commonMain\").dependencies { implementation(project(\"$domain\")) }\n",
        )
        val domainSources = fixture.moduleScript(domain).parentFile.resolve("src/commonMain/kotlin")
        domainSources.mkdirs()
        domainSources.resolve("NotesRepository.kt").writeText(
            """
            package com.ejemplo.notes.domain

            interface NotesRepository {
                suspend fun sync(): String
            }
            """.trimIndent(),
        )
        val dataSources = fixture.moduleScript(data).parentFile.resolve("src/commonMain/kotlin")
        dataSources.mkdirs()
        dataSources.resolve("NotesRepositoryImpl.kt").writeText(
            """
            package com.ejemplo.notes.data

            import com.ejemplo.notes.domain.NotesRepository
            import com.keltam.kore.KoreModule
            import com.keltam.kore.Repository

            @Repository
            class NotesRepositoryImpl : NotesRepository {
                override suspend fun sync(): String = "desde data"
            }

            @KoreModule
            class NotesBindings

            fun notesModule() = NotesBindings().koinModule
            """.trimIndent(),
        )

        val result = runner(
            fixture,
            "$data:assemble",
            "-Pkore.ios=false",
            "-Pandroid.kmp.use.jvm.platform.type=false",
            "--no-configuration-cache",
        ).build()
        assertEquals(TaskOutcome.SUCCESS, result.task("$data:kspCommonMainKotlinMetadata")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task("$data:compileKotlinDesktop")?.outcome)
        assertTrue(
            result.tasks.any {
                it.path.startsWith("$data:compile") && "Android" in it.path && it.outcome == TaskOutcome.SUCCESS
            },
        )
    }

    @Test
    fun givenCheckoutPluginAndProcessor_whenRunningJvmApp_thenCompilesAndStarts() {
        val fixture = jvmAppFixture(withKoreBuild = true)
        fixture.resolve("consumer/src/main/kotlin/Main.kt").apply {
            parentFile.mkdirs()
            writeText(
                """
                package com.ejemplo.start

                import com.keltam.kore.Repository
                import kotlinx.coroutines.runBlocking
                import org.koin.core.context.stopKoin

                interface GreetingRepository {
                    suspend fun greeting(): String
                }

                @Repository
                class GreetingRepositoryImpl : GreetingRepository {
                    override suspend fun greeting(): String = "hola"
                }

                fun main() {
                    val repository = startKore().koin.get<GreetingRepository>()
                    check(value = repository is GreetingRepositoryQueued)
                    check(value = runBlocking { repository.greeting() } == "hola")
                    stopKoin()
                    val app = startKore { properties(values = mapOf(pair = "mode" to "configured")) }
                    check(value = app.koin.getProperty<String>(key = "mode") == "configured")
                    stopKoin()
                    println(message = "Kore arrancó")
                }
                """.trimIndent(),
            )
        }

        val result = runner(fixture, ":consumer:run").build()
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:run")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task(":consumer:generateKoreStart")?.outcome)
        assertContains(result.output, "Kore arrancó")
        val modules = fixture.resolve("consumer/build/generated/ksp/main/kotlin/com/ejemplo/start/KoreModules.kt")
        assertContains(modules.readText(), "val koreModules")
        assertFalse("fun startKore" in modules.readText())
    }

    @Test
    fun givenLayeredJvmApp_whenRunning_thenCompilesDomainWithAnnotationsAndStarts() {
        val fixture = fixture(
            "",
            withKoreBuild = true,
        )
        val domain = ":features:notes:domain"
        val data = ":features:notes:data"
        val ui = ":features:notes:ui"
        val app = ":apps:main"
        val modules = mapOf(
            domain to emptyList(),
            data to listOf(domain),
            ui to listOf(domain),
            app to listOf(data, ui),
        )
        fixture.resolve("settings.gradle.kts").appendText(modules.keys.joinToString("") { "\ninclude(\"$it\")" })
        modules.forEach { (module, dependencies) ->
            fixture.moduleScript(module).apply {
                parentFile.mkdirs()
                writeText(
                    """
                    plugins {
                        id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
                        id("com.google.devtools.ksp") version "$kspVersion"
                        id("com.keltam.kore") version "$koreVersion"
                        ${if (module == app) """id("application")""" else ""}
                    }
                    repositories {
                        google()
                        mavenCentral()
                    }
                    group = "com.ejemplo.capas"
                    kore { formatting = false }
                    """.trimIndent() + "\n",
                )
                dependencies.forEach { appendText("dependencies { implementation(project(\"$it\")) }\n") }
            }
        }
        fixture.moduleScript(domain).appendText(
            """
            val resolvedCompileClasspath = configurations.named("compileClasspath")
            val checkDomainClasspath by tasks.registering {
                doLast {
                    val components = resolvedCompileClasspath.get().incoming.resolutionResult.allComponents
                    val projects = components.map { it.id }.filterIsInstance<
                        org.gradle.api.artifacts.component.ProjectComponentIdentifier
                    >()
                    check(projects.any { it.projectPath == ":kore-annotations" }) {
                        "compileClasspath debe resolver kore-annotations del checkout: ${'$'}components"
                    }
                    check(projects.any { it.projectPath == ":kore-output" }) {
                        "compileClasspath debe resolver kore-output del checkout: ${'$'}components"
                    }
                    val runtimes = setOf("kore", "kore-desktop", "kore-jvm")
                    check(projects.none { it.projectPath == ":kore" } && components.none {
                        val module = it.moduleVersion
                        module != null && module.group == "com.keltam.kore" && module.name in runtimes
                    }) {
                        "compileClasspath de domain contiene el runtime de Kore: ${'$'}components"
                    }
                }
            }
            tasks.named("check") { dependsOn(checkDomainClasspath) }
            """.trimIndent() + "\n",
        )
        fixture.moduleScript(app).appendText("application { mainClass.set(\"com.ejemplo.capas.MainKt\") }\n")

        fixture.writeJvmSource(
            domain,
            "NotesDomain.kt",
            """
            package com.ejemplo.capas.domain

            import com.keltam.kore.UseCase

            interface NotesRepository {
                fun firstNote(): String
            }

            @UseCase
            class ReadNoteUC(private val repository: NotesRepository) {
                operator fun invoke(): String = "Nota: " + repository.firstNote()
            }
            """,
        )
        fixture.writeJvmSource(
            data,
            "NotesRepositoryImpl.kt",
            """
            package com.ejemplo.capas.data

            import com.ejemplo.capas.domain.NotesRepository
            import com.keltam.kore.Repository

            @Repository
            class NotesRepositoryImpl : NotesRepository {
                override fun firstNote(): String = "desde data"
            }
            """,
        )
        fixture.writeJvmSource(
            ui,
            "NotesViewModel.kt",
            """
            package com.ejemplo.capas.ui

            import androidx.lifecycle.SavedStateHandle
            import com.ejemplo.capas.domain.ReadNoteUC
            import com.keltam.kore.Action
            import com.keltam.kore.KoreModel
            import com.keltam.kore.KoreViewModel
            import com.keltam.kore.UiEffect
            import com.keltam.kore.UiIntent
            import com.keltam.kore.UiState

            data class NotesState(val note: String = "") : UiState
            sealed interface NotesIntent : UiIntent {
                data object Refresh : NotesIntent
            }
            sealed interface NotesEffect : UiEffect

            @KoreModel
            class NotesViewModel(handle: SavedStateHandle, private val readNote: ReadNoteUC) :
                KoreViewModel<NotesState, NotesIntent, NotesEffect>(
                    savedStateHandle = handle,
                    defaultUiState = { NotesState() },
                ) {

                @Action(NotesIntent.Refresh::class)
                fun refresh() {
                    val note = firstNote()
                    setUiState { copy(note = note) }
                }

                fun firstNote(): String = readNote()
            }
            """,
        )
        fixture.writeJvmSource(
            app,
            "Main.kt",
            """
            package com.ejemplo.capas

            import androidx.lifecycle.SavedStateHandle
            import androidx.lifecycle.viewModelScope
            import com.ejemplo.capas.ui.NotesViewModel
            import kotlinx.coroutines.cancel
            import org.koin.core.context.stopKoin
            import org.koin.core.parameter.parametersOf

            fun main() {
                val app = startKore()
                try {
                    val model = app.koin.get<NotesViewModel> { parametersOf(SavedStateHandle()) }
                    try {
                        println(message = model.firstNote())
                    } finally {
                        model.viewModelScope.cancel()
                    }
                } finally {
                    stopKoin()
                }
            }
            """,
        )

        val result = runner(fixture, "$app:run", "check", "--no-configuration-cache").build()
        assertEquals(TaskOutcome.SUCCESS, result.task("$domain:compileKotlin")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task("$domain:checkDomainClasspath")?.outcome)
        assertEquals(TaskOutcome.SUCCESS, result.task("$app:run")?.outcome)
        assertContains(result.output, "Nota: desde data")
        modules.keys.forEach { module ->
            assertEquals(TaskOutcome.SUCCESS, result.task("$module:koreCheckModules")?.outcome, module)
            assertEquals(TaskOutcome.SUCCESS, result.task("$module:check")?.outcome, module)
        }
    }

    @Test
    fun givenMissingKspClasspath_whenApplyingPlugin_thenReportsInstructions() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            """,
        )
        val result = runner(fixture, ":consumer:help").buildAndFail()
        assertContains(result.output, "Kore (:consumer) requiere KSP")
        assertContains(result.output, "Declara id(\"com.google.devtools.ksp\")")
    }

    @Test
    fun givenNoAgpKotlinOrKsp_whenLoadingPlugin_thenSucceeds() {
        val fixture = fixture(
            """
            plugins {
                id("com.keltam.kore") version "$koreVersion"
            }
            """,
        )
        val result = runner(fixture, ":consumer:help").buildAndFail()
        assertContains(result.output, "Kore (:consumer) requiere KSP")
    }

    @Test
    fun givenAppWithoutPackage_whenConfiguring_thenFails() {
        val fixture = fixture(
            """
            plugins {
                id("org.jetbrains.kotlin.jvm") version "$kotlinVersion"
                id("com.google.devtools.ksp") version "$kspVersion"
                id("com.keltam.kore") version "$koreVersion"
            }
            group = ""
            kore { app() }
            """,
        )
        val result = runner(fixture, ":consumer:help").buildAndFail()
        assertContains(result.output, "Kore (:consumer): la app necesita un paquete")
    }

    @Test
    fun givenGroovyScript_whenApplyingPlugin_thenConfiguresAppAndExclusions() {
        val fixture = fixture(
            """
            plugins {
                id 'org.jetbrains.kotlin.jvm' version '$kotlinVersion'
                id 'com.google.devtools.ksp' version '$kspVersion'
                id 'com.keltam.kore' version '$koreVersion'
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
}
