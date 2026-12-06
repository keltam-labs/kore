package com.gucodero.kore.compiler

import com.tschuchort.compiletesting.JvmCompilationResult
import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.net.URLClassLoader
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.koin.core.error.DefinitionOverrideException
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue

@OptIn(ExperimentalCompilerApi::class)
class DiscoveryProcessorTest {

    @Test
    fun givenGeneratedApp_whenStartedWithOrWithoutExtraModule_thenResolvesViewModel() {
        val app = compile(
            SourceFile.kotlin(
                "App.kt",
                """
                package app

                import androidx.lifecycle.SavedStateHandle
                import androidx.lifecycle.viewModelScope
                import com.gucodero.kore.*
                import kotlinx.coroutines.*
                import org.koin.core.KoinApplication
                import org.koin.core.context.stopKoin
                import org.koin.core.parameter.parametersOf
                import org.koin.dsl.module

                @Single fun message(): String = "generado"

                data class State(val text: String = "") : UiState
                sealed interface Intent : UiIntent {
                    data object Load : Intent
                }
                sealed interface Effect : UiEffect

                @KoreModel
                class AppViewModel(handle: SavedStateHandle, private val message: String, private val count: Int?) :
                    KoreViewModel<State, Intent, Effect>(handle, { State() }) {
                    @Action(Intent.Load::class)
                    fun load() {
                        setUiState { State("${'$'}message:${'$'}count") }
                    }
                }

                object Check {
                    fun run(): String {
                        val previous = KoreDispatchers.provider
                        KoreDispatchers.provider = object : DispatcherProvider {
                            override val main: CoroutineDispatcher = Dispatchers.Unconfined
                        }
                        try {
                            val plain = resolve(startKore())
                            val extra = module {
                                single { "extra" }
                                single { 2 }
                            }
                            return plain + " " + resolve(startKore { modules(extra) })
                        } finally {
                            KoreDispatchers.provider = previous
                        }
                    }

                    private fun resolve(app: KoinApplication): String {
                        try {
                            val vm = app.koin.get<AppViewModel> { parametersOf(SavedStateHandle()) }
                            try {
                                vm.execUiIntent(Intent.Load)
                                return vm.uiState.text
                            } finally {
                                vm.viewModelScope.cancel()
                            }
                        } finally {
                            stopKoin()
                        }
                    }
                }
                """,
            ),
            options = appOptions,
        )

        assertOk(app)
        val generated = app.generatedFiles().getValue("KoreModules.kt")
        assertContains(generated, "public fun startKore(config: KoinAppDeclaration): KoinApplication")
        assertContains(generated, "public fun startKore(): KoinApplication")
        assertTrue(generated.indexOf("config()") in 0 until generated.indexOf("modules(koreModules)"))
        assertEquals("generado:null generado:2", app.run("app.Check"))
    }

    @Test
    fun givenDuplicateKey_whenStartedWithOverridesDisabled_thenThrowsDefinitionOverrideException() {
        val app = compile(
            SourceFile.kotlin(
                "App.kt",
                """
                package app

                import com.gucodero.kore.Single
                import org.koin.core.context.stopKoin
                import org.koin.dsl.module

                @Single fun message(): String = "generado"

                object Check {
                    fun run(): String {
                        val extra = module { single { "extra" } }
                        try {
                            startKore {
                                allowOverride(false)
                                modules(extra)
                            }
                            return "arrancó"
                        } finally {
                            stopKoin()
                        }
                    }
                }
                """,
            ),
            options = appOptions,
        )

        assertOk(app)
        val failure = assertFailsWith<InvocationTargetException> { app.run("app.Check") }
        assertIs<DefinitionOverrideException>(failure.targetException)
    }

    @Test
    fun givenFeatureOnClasspath_whenAppExcludesIt_thenOnlyAppDefinitionsLoad() {
        val feature = feature(":feature:notes", notes)
        val app = compile(
            SourceFile.kotlin(
                "App.kt",
                """
                package app

                import com.gucodero.kore.Single
                import notes.Notes
                import org.koin.core.context.stopKoin

                @Single class AppService

                object Check {
                    fun run(): String {
                        val koin = startKore().koin
                        try {
                            return "${'$'}{koin.get<AppService>()::class.simpleName} ${'$'}{koin.getOrNull<Notes>()}"
                        } finally {
                            stopKoin()
                        }
                    }
                }
                """,
            ),
            classpath = listOf(feature.outputDirectory),
            options = appOptions + ("kore.exclude" to " :feature:notes "),
        )

        assertOk(app)
        assertEquals("AppService null", app.run("app.Check"))
        assertFalse("KoreModule__cfeature_cnotes" in app.generatedFiles().getValue("KoreModules.kt"))
    }

    @Test
    fun givenOnlyIntermediateFeatureOnCompileClasspath_whenAppRuns_thenIndirectDefinitionsLoad() {
        val a = feature(":feature:notes", notes)
        val b = intermediate(a)
        val app = discoveryApp(b.outputDirectory)
        assertOk(app)
        assertFalse("KoreModule__cfeature_cnotes" in app.generatedFiles().getValue("KoreModules.kt"))

        // A queda fuera del classpath de compilación de la app y entra en el de ejecución, como con implementation.
        val urls = listOf(app.outputDirectory, b.outputDirectory, a.outputDirectory).map { it.toURI().toURL() }
        URLClassLoader(urls.toTypedArray(), javaClass.classLoader).use { loader ->
            val check = loader.loadClass("app.Check")
            assertEquals("AppService Summary Notes", check.getMethod("run").invoke(check.getField("INSTANCE").get(null)))
        }
    }

    @Test
    fun givenFeatureReachedByTwoPaths_whenAppRunsWithoutOverrides_thenKoinLoadsItOnce() {
        val a = feature(":feature:notes", notes)
        val b = intermediate(a)
        val app = discoveryApp(b.outputDirectory, a.outputDirectory)
        assertOk(app)

        val exported = app.generatedFiles().getValue("KoreModules.kt")
        assertContains(exported, "KoreModule__cfeature_cnotes.module,\n    KoreModule__csummary.module,")
        assertEquals("AppService Summary Notes", app.run("app.Check"))
    }

    @Test
    fun givenAnnotatedAppAndLegacyFeature_whenDiscovering_thenExportsSameFeatureModule() {
        val feature = feature(
            ":feature:notes",
            SourceFile.kotlin(
                "Notes.kt",
                "package notes\n@com.gucodero.kore.KoreModule class NotesKore",
            ),
        )
        val app = compile(
            SourceFile.kotlin(
                "App.kt",
                """
                package app

                import notes.NotesKore
                import notes.koinModule
                import com.gucodero.kore.Kore

                @Kore class AppKore

                object Check {
                    fun run(): String = (AppKore().koinModules[1] === NotesKore().koinModule).toString()
                }
                """,
            ),
            classpath = listOf(feature.outputDirectory),
        )
        assertOk(app)
        assertEquals("true", app.run("app.Check"))
        assertFalse("KoreModules.kt" in app.generatedFiles())
        assertFalse("startKore" in app.generatedFiles().getValue("AppKoreKoin.kt"))
    }

    @Test
    fun givenIndirectApiWithoutInstance_whenAppIsCompiled_thenReportsOriginalModuleId() {
        val a = feature(
            ":feature:network",
            SourceFile.kotlin(
                "Network.kt",
                """
                package network

                import com.gucodero.kore.ktorfit.Api
                import de.jensklingenberg.ktorfit.Ktorfit

                @Api(ktorfit = "auth") interface AuthApi
                fun Ktorfit.createAuthApi(): AuthApi = object : AuthApi {}
                """,
            ),
        )
        val b = feature(":summary", empty, classpath = listOf(a.outputDirectory))
        val withoutKtorfit = System.getProperty("java.class.path").split(File.pathSeparator)
            .map(::File).filterNot { "ktorfit" in it.name }
        val appClasspath = withoutKtorfit + b.outputDirectory
        val app = compile(empty, classpath = appClasspath, inheritClassPath = false, options = appOptions)

        assertFailure(app, "@Api network.AuthApi (de :feature:network) pide la instancia de Ktorfit \"auth\"")
        assertOk(
            compile(
                empty,
                classpath = appClasspath,
                inheritClassPath = false,
                options = appOptions + ("kore.exclude" to ":summary"),
            ),
        )
    }

    @Test
    fun givenKtorfitInstanceReachedTwice_whenAppIsCompiled_thenValidatesItOnce() {
        val a = feature(
            ":network",
            SourceFile.kotlin(
                "Network.kt",
                """
                package network

                import com.gucodero.kore.ktorfit.KtorfitInstance
                import de.jensklingenberg.ktorfit.Ktorfit

                @KtorfitInstance(name = "auth") fun auth(): Ktorfit = error("Solo se valida el registro")
                """,
            ),
        )
        val b = feature(":summary", empty, classpath = listOf(a.outputDirectory))
        val appClasspath = listOf(a.outputDirectory, b.outputDirectory)
        assertOk(compile(empty, classpath = appClasspath, options = appOptions))

        val duplicate = SourceFile.kotlin(
            "App.kt",
            """
            package app

            import com.gucodero.kore.ktorfit.KtorfitInstance
            import de.jensklingenberg.ktorfit.Ktorfit

            @KtorfitInstance(name = "auth") fun auth(): Ktorfit = error("Solo se valida el registro")
            """,
        )
        val app = compile(duplicate, classpath = appClasspath, options = appOptions + ("kore.moduleId" to ":app"))
        assertFailure(app, "La instancia de Ktorfit \"auth\" se declara más de una vez: app.auth, :network")
    }

    @Test
    fun givenUnknownExclusion_whenAppIsCompiled_thenReportsTheId() {
        val result = compile(empty, options = appOptions + ("kore.exclude" to ":missing"))

        assertFailure(result, "kore.exclude lista :missing, pero no se encontró su pista")
    }

    @Test
    fun givenExclusionStillIncludedByAnotherFeature_whenAppIsCompiled_thenReportsBothIds() {
        val a = feature(":feature:notes", notes)
        val b = intermediate(a)
        val result = compile(
            empty,
            classpath = listOf(a.outputDirectory, b.outputDirectory),
            options = appOptions + ("kore.exclude" to ":feature:notes"),
        )

        assertFailure(result, "kore.exclude no puede quitar :feature:notes mientras se incluya :summary")
    }

    @Test
    fun givenAppWithoutPackage_whenCompiled_thenReportsRequiredOption() {
        assertFailure(compile(empty, options = mapOf("kore.app" to "true")), "Una app sin @Kore necesita kore.package")
    }

    @Test
    fun givenStartDisabled_whenAppIsCompiled_thenOnlyModulesAreExported() {
        val result = compile(empty, options = appOptions + ("kore.start" to "false"))

        assertOk(result)
        val generated = result.generatedFiles().getValue("KoreModules.kt")
        assertContains(generated, "val koreModules")
        assertFalse(result.generatedFiles().values.any { "fun startKore" in it })
    }

    @Test
    fun givenAnnotatedAppWithPluginStart_whenCompiled_thenKeepsLegacyExtensionAndExportsModules() {
        val source = SourceFile.kotlin("App.kt", "package legacy\n@com.gucodero.kore.Kore class AppKore")
        val result = compile(source, options = appOptions + ("kore.start" to "false"))

        assertOk(result)
        val generated = result.generatedFiles()
        assertContains(generated.getValue("AppKoreKoin.kt"), "val AppKore.koinModules")
        assertContains(generated.getValue("KoreModules.kt"), "internal val koreModules")
        assertFalse(generated.values.any { "fun startKore" in it })
    }

    @Test
    fun givenInvalidOptions_whenCompiled_thenReportsEachError() {
        val result = compile(empty, options = mapOf("kore.app" to "yes", "kore.start" to "yes", "kore.moduleId" to " "))

        assertFailure(result, "kore.app solo acepta true o false")
        assertContains(result.messages, "[Kore] kore.start solo acepta true o false")
        assertContains(result.messages, "[Kore] kore.moduleId no puede estar vacío")
    }

    @Test
    fun givenFeatureWithAppOption_whenCompiled_thenReportsConflict() {
        val source = SourceFile.kotlin("Feature.kt", "package feature\n@com.gucodero.kore.KoreModule class Feature")

        assertFailure(compile(source, options = appOptions), "kore.app=true no admite un punto de entrada @KoreModule")
    }

    @Test
    fun givenModuleIdsWithDifferentSeparators_whenCompiledTogether_thenEachHasItsOwnClass() {
        val nested = feature(":feature:notes", SourceFile.kotlin("Empty.kt", "package nested\nclass Empty"))
        val hyphen = feature(":feature-notes", SourceFile.kotlin("Empty.kt", "package hyphen\nclass Empty"))
        val underscore = feature(":feature_notes", SourceFile.kotlin("Empty.kt", "package underscore\nclass Empty"))
        val app = compile(
            empty,
            classpath = listOf(nested.outputDirectory, hyphen.outputDirectory, underscore.outputDirectory),
            options = appOptions,
        )

        assertOk(app)
        val export = app.generatedFiles().getValue("KoreModules.kt")
        assertContains(export, "KoreModule__cfeature_cnotes.module")
        assertContains(export, "KoreModule__cfeature_x002dnotes.module")
        assertContains(export, "KoreModule__cfeature__notes.module")
    }

    @Test
    fun givenTwoVisibleHintsWithSameId_whenCompiled_thenReportsBothClasses() {
        val hints = compile(
            SourceFile.kotlin(
                "Hints.kt",
                """
                package com.gucodero.kore.generated

                import com.gucodero.kore.KoreModuleHint

                @KoreModuleHint(id = ":shared") object First
                @KoreModuleHint(id = ":shared") object Second
                """,
            ),
        ).also(::assertOk)
        val app = compile(empty, classpath = listOf(hints.outputDirectory), options = appOptions)

        assertFailure(app, "Varias pistas tienen el mismo id ':shared'")
        assertContains(app.messages, "com.gucodero.kore.generated.First")
        assertContains(app.messages, "com.gucodero.kore.generated.Second")
    }

    @Test
    fun givenExcludedHintWithSameClassName_whenCompiled_thenReportsCollision() {
        val feature = compile(
            SourceFile.kotlin(
                "Hint.kt",
                """
                package com.gucodero.kore.generated

                @com.gucodero.kore.KoreModuleHint(id = ":other")
                object KoreModule__capp
                """,
            ),
        ).also(::assertOk)
        val app = compile(
            empty,
            classpath = listOf(feature.outputDirectory),
            options = appOptions + mapOf("kore.moduleId" to ":app", "kore.exclude" to ":other"),
        )

        assertFailure(app, "kore.moduleId ':app' entra en conflicto con la pista de ':other'")
    }

    @Test
    fun givenPlainKotlinWithoutOptions_whenCompiled_thenGeneratesNothing() {
        val result = compile(empty)

        assertOk(result)
        assertTrue(result.generatedFiles().isEmpty())
    }

    @Test
    fun givenKoreDeclarationWithoutModuleId_whenCompiled_thenReportsMissingId() {
        assertFailure(compile(notes), "Este módulo Gradle usa Kore pero no tiene punto de entrada: pasa kore.moduleId")
    }

    @Test
    fun givenIndirectExclusion_whenCompiled_thenReportsOnlyTheIncludingHint() {
        val a = feature(":feature:notes", notes)
        val b = intermediate(a)
        val app = compile(
            empty,
            classpath = listOf(b.outputDirectory),
            options = appOptions + ("kore.exclude" to ":feature:notes"),
        )

        assertFailure(app, "kore.exclude no puede quitar :feature:notes mientras se incluya :summary")
        assertEquals(1, app.messages.lineSequence().count { "[Kore]" in it }, app.messages)
    }

    @Test
    fun givenDuplicateLocalKtorfitInstancesInDiscoveryApp_whenCompiled_thenReportsTheirFunctionsOncePerDeclaration() {
        val app = compile(
            SourceFile.kotlin(
                "Instances.kt",
                """
                package app

                import com.gucodero.kore.ktorfit.KtorfitInstance
                import de.jensklingenberg.ktorfit.Ktorfit

                @KtorfitInstance(name = "auth") fun first(): Ktorfit = error("Solo se valida el registro")
                @KtorfitInstance(name = "auth") fun second(): Ktorfit = error("Solo se valida el registro")
                """,
            ),
            options = appOptions,
        )

        val diagnostic = """La instancia de Ktorfit "auth" se declara más de una vez"""
        assertFailure(app, diagnostic)
        val errors = app.messages.lineSequence().filter { "[Kore]" in it }.toList()
        assertEquals(2, errors.size, app.messages)
        errors.forEach {
            assertContains(it, diagnostic)
            assertContains(it, "app.first")
            assertContains(it, "app.second")
        }
    }

    @Test
    fun givenAnnotatedAppWithFalseAppOption_whenCompiled_thenReportsConflict() {
        val app = SourceFile.kotlin("App.kt", "package app\n@com.gucodero.kore.Kore class App")

        assertFailure(compile(app, options = mapOf("kore.app" to "false")), "kore.app=false no admite un punto de entrada @Kore")
    }

    @Test
    fun givenExplicitFeatureWithIndirectApi_whenInstanceIsMissing_thenReportsOriginalId() {
        val network = feature(
            ":network",
            SourceFile.kotlin(
                "Network.kt",
                """
                package network

                import com.gucodero.kore.ktorfit.Api
                import de.jensklingenberg.ktorfit.Ktorfit

                @Api(ktorfit = "auth") interface AuthApi
                fun Ktorfit.createAuthApi(): AuthApi = object : AuthApi {}
                """,
            ),
        )
        val summary = explicitFeature("summary", classpath = listOf(network.outputDirectory))

        assertFailure(
            explicitApp("summary.SummaryKore::class", summary.outputDirectory),
            "@Api network.AuthApi (de :network) pide la instancia de Ktorfit \"auth\"",
        )
    }

    @Test
    fun givenExplicitFeatureWithIndirectInstance_whenAppDeclaresItAgain_thenReportsOriginalId() {
        val network = explicitFeature("network", body = authInstance)
        val summary = explicitFeature("summary", classpath = listOf(network.outputDirectory))

        assertFailure(
            explicitApp("summary.SummaryKore::class", summary.outputDirectory, body = authInstance),
            """La instancia de Ktorfit "auth" se declara más de una vez: app.auth, :network""",
        )
    }

    @Test
    fun givenExplicitAppListingDirectAndIndirectFeatures_whenCompiled_thenValidatesInstanceOnce() {
        val network = explicitFeature("network", body = authInstance)
        val summary = explicitFeature("summary", classpath = listOf(network.outputDirectory))

        assertOk(explicitApp("summary.SummaryKore::class, network.NetworkKore::class", summary.outputDirectory, network.outputDirectory))
    }

    private fun explicitFeature(
        pkg: String,
        body: String = "",
        classpath: List<File> = emptyList(),
    ): JvmCompilationResult = feature(
        ":$pkg",
        SourceFile.kotlin(
            "Entry.kt",
            """
            package $pkg

            @com.gucodero.kore.KoreModule class ${pkg.replaceFirstChar { it.uppercaseChar() }}Kore
            $body
            """,
        ),
        classpath,
    )

    private fun explicitApp(modules: String, vararg classpath: File, body: String = ""): JvmCompilationResult = compile(
        SourceFile.kotlin(
            "App.kt",
            """
            package app

            @com.gucodero.kore.Kore(modules = [$modules]) class App
            $body
            """,
        ),
        classpath = classpath.toList(),
    )

    private val authInstance = """
        @com.gucodero.kore.ktorfit.KtorfitInstance(name = "auth")
        fun auth(): de.jensklingenberg.ktorfit.Ktorfit = error("Solo se valida el registro")
    """.trimIndent()

    private fun intermediate(a: JvmCompilationResult): JvmCompilationResult = feature(
        ":summary",
        SourceFile.kotlin(
            "Summary.kt",
            """
            package summary

            import com.gucodero.kore.Single
            import notes.Notes
            import org.koin.core.Koin

            @Single class Summary

            fun notesName(koin: Koin): String = koin.get<Notes>()::class.simpleName.orEmpty()
            """,
        ),
        classpath = listOf(a.outputDirectory),
    )

    private fun discoveryApp(vararg classpath: File): JvmCompilationResult = compile(
        SourceFile.kotlin(
            "App.kt",
            """
            package app

            import com.gucodero.kore.Single
            import org.koin.dsl.koinApplication
            import summary.Summary
            import summary.notesName

            @Single class AppService

            object Check {
                fun run(): String = koinApplication {
                    allowOverride(false)
                    modules(koreModules)
                }.run {
                    "${'$'}{koin.get<AppService>()::class.simpleName} ${'$'}{koin.get<Summary>()::class.simpleName} ${'$'}{notesName(koin)}"
                }
            }
            """,
        ),
        classpath = classpath.toList(),
        options = appOptions,
    )

    private fun feature(id: String, source: SourceFile, classpath: List<File> = emptyList()): JvmCompilationResult =
        compile(source, classpath = classpath, options = mapOf("kore.moduleId" to id)).also(::assertOk)

    private fun assertOk(result: JvmCompilationResult) = assertEquals(ExitCode.OK, result.exitCode, result.messages)

    private fun assertFailure(result: JvmCompilationResult, expected: String) {
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        assertContains(result.messages, "[Kore] $expected")
    }

    private val appOptions = mapOf("kore.app" to "true", "kore.package" to "app")
    private val empty = SourceFile.kotlin("Empty.kt", "package test\nclass Empty")
    private val notes = SourceFile.kotlin("Notes.kt", "package notes\n@com.gucodero.kore.Single class Notes")
}
