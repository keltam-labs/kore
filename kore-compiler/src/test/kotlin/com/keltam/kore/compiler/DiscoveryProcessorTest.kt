package com.keltam.kore.compiler

import com.tschuchort.compiletesting.JvmCompilationResult
import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.koin.core.error.DefinitionOverrideException
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.net.URLClassLoader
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
                name = "App.kt",
                contents = """
                package app

                import androidx.lifecycle.SavedStateHandle
                import androidx.lifecycle.viewModelScope
                import com.keltam.kore.*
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

        assertOk(result = app)
        val generated = app.generatedFilesByName().getValue(key = "KoreModules.kt")
        assertContains(
            charSequence = generated,
            other = "public fun startKore(config: KoinAppDeclaration): KoinApplication",
        )
        assertContains(
            charSequence = generated,
            other = "public fun startKore(): KoinApplication",
        )
        assertTrue(
            actual =
                generated.indexOf(string = "config()") in 0 until generated.indexOf(string = "modules(koreModules)"),
        )
        assertEquals(
            expected = "generado:null generado:2",
            actual = app.run(className = "app.Check"),
        )
    }

    @Test
    fun givenDuplicateKey_whenStartedWithOverridesDisabled_thenThrowsDefinitionOverrideException() {
        val app = compile(
            SourceFile.kotlin(
                name = "App.kt",
                contents = """
                package app

                import com.keltam.kore.Single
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

        assertOk(result = app)
        val failure = assertFailsWith<InvocationTargetException> { app.run(className = "app.Check") }
        assertIs<DefinitionOverrideException>(value = failure.targetException)
    }

    @Test
    fun givenFeatureOnClasspath_whenAppExcludesIt_thenOnlyAppDefinitionsLoad() {
        val feature = feature(
            id = ":feature:notes",
            source = notes,
        )
        val app = compile(
            SourceFile.kotlin(
                name = "App.kt",
                contents = """
                package app

                import com.keltam.kore.Single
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
            classpath = listOf(element = feature.outputDirectory),
            options = appOptions + ("kore.exclude" to " :feature:notes "),
        )

        assertOk(result = app)
        assertEquals(
            expected = "AppService null",
            actual = app.run(className = "app.Check"),
        )
        assertFalse(
            actual =
                "KoreModule__cfeature_cnotes" in app.generatedFilesByName().getValue(key = "KoreModules.kt"),
        )
    }

    @Test
    fun givenOnlyIntermediateFeatureOnCompileClasspath_whenAppRuns_thenIndirectDefinitionsLoad() {
        val a = feature(
            id = ":feature:notes",
            source = notes,
        )
        val b = intermediate(a = a)
        val app = discoveryApp(b.outputDirectory)
        assertOk(result = app)
        assertFalse(
            actual =
                "KoreModule__cfeature_cnotes" in app.generatedFilesByName().getValue(key = "KoreModules.kt"),
        )

        // A queda fuera del classpath de compilación de la app y entra en el de ejecución, como con implementation.
        val urls = listOf(app.outputDirectory, b.outputDirectory, a.outputDirectory).map { it.toURI().toURL() }
        URLClassLoader(urls.toTypedArray(), javaClass.classLoader).use { loader ->
            val check = loader.loadClass("app.Check")
            assertEquals(
                expected = "AppService Summary Notes",
                actual = check.getMethod("run").invoke(check.getField("INSTANCE").get(null)),
            )
        }
    }

    @Test
    fun givenFeatureReachedByTwoPaths_whenAppRunsWithoutOverrides_thenKoinLoadsItOnce() {
        val a = feature(
            id = ":feature:notes",
            source = notes,
        )
        val b = intermediate(a = a)
        val app = discoveryApp(b.outputDirectory, a.outputDirectory)
        assertOk(result = app)

        val exported = app.generatedFilesByName().getValue(key = "KoreModules.kt")
        assertContains(
            charSequence = exported,
            other = "KoreModule__cfeature_cnotes.module,\n    KoreModule__csummary.module,",
        )
        assertEquals(
            expected = "AppService Summary Notes",
            actual = app.run(className = "app.Check"),
        )
    }

    @Test
    fun givenAnnotatedAppAndLegacyFeature_whenDiscovering_thenExportsSameFeatureModule() {
        val feature = feature(
            id = ":feature:notes",
            source = SourceFile.kotlin(
                name = "Notes.kt",
                contents = "package notes\n@com.keltam.kore.KoreModule class NotesKore",
            ),
        )
        val app = compile(
            SourceFile.kotlin(
                name = "App.kt",
                contents = """
                package app

                import notes.NotesKore
                import notes.koinModule
                import com.keltam.kore.Kore

                @Kore class AppKore

                object Check {
                    fun run(): String = (AppKore().koinModules[1] === NotesKore().koinModule).toString()
                }
                """,
            ),
            classpath = listOf(element = feature.outputDirectory),
        )
        assertOk(result = app)
        assertEquals(
            expected = "true",
            actual = app.run(className = "app.Check"),
        )
        assertFalse(actual = "KoreModules.kt" in app.generatedFilesByName())
        assertFalse(actual = "startKore" in app.generatedFilesByName().getValue(key = "AppKoreKoin.kt"))
    }

    @Test
    fun givenIndirectRemoteSourceWithoutClient_whenAppIsCompiled_thenReportsContract() {
        val a = feature(
            id = ":feature:network",
            source = SourceFile.kotlin(
                name = "Network.kt",
                contents = """
                package network

                import com.keltam.kore.RemoteDS
                import com.keltam.kore.networking.Get
                import com.keltam.kore.networking.NetworkOutput

                @RemoteDS(client = "auth")
                interface AuthRemoteDS {
                    @Get("auth") suspend fun auth(): NetworkOutput<String>
                }
                """,
            ),
        )
        val b = feature(
            id = ":summary",
            source = empty,
            classpath = listOf(element = a.outputDirectory),
        )
        val appClasspath = listOf(element = b.outputDirectory)
        val app = compile(
            empty,
            classpath = appClasspath,
            options = appOptions,
        )

        assertFailure(
            result = app,
            expected = "@RemoteDS network.AuthRemoteDS pide el HttpClient con nombre \"auth\" (de :feature:network)",
        )
        assertOk(
            result = compile(
                empty,
                classpath = appClasspath,
                options = appOptions + ("kore.exclude" to ":summary"),
            ),
        )
    }

    @Test
    fun givenHttpClientInstanceReachedTwice_whenAppIsCompiled_thenValidatesItOnce() {
        val a = feature(
            id = ":network",
            source = SourceFile.kotlin(
                name = "Network.kt",
                contents = """
                package network

                import com.keltam.kore.networking.HttpClientInstance
                import io.ktor.client.HttpClient

                @HttpClientInstance(name = "auth") fun auth(): HttpClient = error("Solo se valida el registro")
                """,
            ),
        )
        val b = feature(
            id = ":summary",
            source = empty,
            classpath = listOf(element = a.outputDirectory),
        )
        val appClasspath = listOf(a.outputDirectory, b.outputDirectory)
        assertOk(
            result = compile(
                empty,
                classpath = appClasspath,
                options = appOptions,
            ),
        )

        val duplicate = SourceFile.kotlin(
            name = "App.kt",
            contents = """
            package app

            import com.keltam.kore.networking.HttpClientInstance
            import io.ktor.client.HttpClient

            @HttpClientInstance(name = "auth") fun auth(): HttpClient = error("Solo se valida el registro")
            """,
        )
        val app = compile(
            duplicate,
            classpath = appClasspath,
            options = appOptions + ("kore.moduleId" to ":app"),
        )
        assertFailure(
            result = app,
            expected = "El HttpClient con nombre \"auth\" se declara más de una vez: app.auth, :network",
        )
    }

    @Test
    fun givenUnknownExclusion_whenAppIsCompiled_thenReportsTheId() {
        val result = compile(
            empty,
            options = appOptions + ("kore.exclude" to ":missing"),
        )

        assertFailure(
            result = result,
            expected = "kore.exclude lista :missing, pero no se encontró su pista",
        )
    }

    @Test
    fun givenExclusionStillIncludedByAnotherFeature_whenAppIsCompiled_thenReportsBothIds() {
        val a = feature(
            id = ":feature:notes",
            source = notes,
        )
        val b = intermediate(a = a)
        val result = compile(
            empty,
            classpath = listOf(a.outputDirectory, b.outputDirectory),
            options = appOptions + ("kore.exclude" to ":feature:notes"),
        )

        assertFailure(
            result = result,
            expected = "kore.exclude no puede quitar :feature:notes mientras se incluya :summary",
        )
    }

    @Test
    fun givenAppWithoutPackage_whenCompiled_thenReportsRequiredOption() {
        assertFailure(
            result = compile(
                empty,
                options = mapOf(pair = "kore.app" to "true"),
            ),
            expected = "Una app sin @Kore necesita kore.package",
        )
    }

    @Test
    fun givenStartDisabled_whenAppIsCompiled_thenOnlyModulesAreExported() {
        val result = compile(
            empty,
            options = appOptions + ("kore.start" to "false"),
        )

        assertOk(result = result)
        val generated = result.generatedFilesByName().getValue(key = "KoreModules.kt")
        assertContains(
            charSequence = generated,
            other = "val koreModules",
        )
        assertFalse(actual = result.generatedFiles().values.any { "fun startKore" in it })
    }

    @Test
    fun givenAnnotatedAppWithPluginStart_whenCompiled_thenKeepsLegacyExtensionAndExportsModules() {
        val source = SourceFile.kotlin(
            name = "App.kt",
            contents = "package legacy\n@com.keltam.kore.Kore class AppKore",
        )
        val result = compile(
            source,
            options = appOptions + ("kore.start" to "false"),
        )

        assertOk(result = result)
        val generated = result.generatedFilesByName()
        assertContains(
            charSequence = generated.getValue(key = "AppKoreKoin.kt"),
            other = "val AppKore.koinModules",
        )
        assertContains(
            charSequence = generated.getValue(key = "KoreModules.kt"),
            other = "internal val koreModules",
        )
        assertFalse(actual = generated.values.any { "fun startKore" in it })
    }

    @Test
    fun givenInvalidOptions_whenCompiled_thenReportsEachError() {
        val result = compile(
            empty,
            options = mapOf("kore.app" to "yes", "kore.start" to "yes", "kore.moduleId" to " "),
        )

        assertFailure(
            result = result,
            expected = "kore.app solo acepta true o false",
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] kore.start solo acepta true o false",
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] kore.moduleId no puede estar vacío",
        )
    }

    @Test
    fun givenFeatureWithAppOption_whenCompiled_thenReportsConflict() {
        val source = SourceFile.kotlin(
            name = "Feature.kt",
            contents = "package feature\n@com.keltam.kore.KoreModule class Feature",
        )

        assertFailure(
            result = compile(
                source,
                options = appOptions,
            ),
            expected = "kore.app=true no admite un punto de entrada @KoreModule",
        )
    }

    @Test
    fun givenModuleIdsWithDifferentSeparators_whenCompiledTogether_thenEachHasItsOwnClass() {
        val nested =
            feature(
                id = ":feature:notes",
                source = SourceFile.kotlin(
                    name = "Empty.kt",
                    contents = "package nested\nclass Empty",
                ),
            )
        val hyphen =
            feature(
                id = ":feature-notes",
                source = SourceFile.kotlin(
                    name = "Empty.kt",
                    contents = "package hyphen\nclass Empty",
                ),
            )
        val underscore =
            feature(
                id = ":feature_notes",
                source = SourceFile.kotlin(
                    name = "Empty.kt",
                    contents = "package underscore\nclass Empty",
                ),
            )
        val app = compile(
            empty,
            classpath = listOf(nested.outputDirectory, hyphen.outputDirectory, underscore.outputDirectory),
            options = appOptions,
        )

        assertOk(result = app)
        val export = app.generatedFilesByName().getValue(key = "KoreModules.kt")
        assertContains(
            charSequence = export,
            other = "KoreModule__cfeature_cnotes.module",
        )
        assertContains(
            charSequence = export,
            other = "KoreModule__cfeature_x002dnotes.module",
        )
        assertContains(
            charSequence = export,
            other = "KoreModule__cfeature__notes.module",
        )
    }

    @Test
    fun givenTwoVisibleHintsWithSameId_whenCompiled_thenReportsBothClasses() {
        val hints = compile(
            SourceFile.kotlin(
                name = "Hints.kt",
                contents = """
                @file:OptIn(com.keltam.kore.KoreInternalApi::class)
                package com.keltam.kore.generated

                import com.keltam.kore.KoreModuleHint

                @KoreModuleHint(id = ":shared") object First
                @KoreModuleHint(id = ":shared") object Second
                """,
            ),
        ).also(block = ::assertOk)
        val app = compile(
            empty,
            classpath = listOf(element = hints.outputDirectory),
            options = appOptions,
        )

        assertFailure(
            result = app,
            expected = "Varias pistas tienen el mismo id ':shared'",
        )
        assertContains(
            charSequence = app.messages,
            other = "com.keltam.kore.generated.First",
        )
        assertContains(
            charSequence = app.messages,
            other = "com.keltam.kore.generated.Second",
        )
    }

    @Test
    fun givenExcludedHintWithSameClassName_whenCompiled_thenReportsCollision() {
        val feature = compile(
            SourceFile.kotlin(
                name = "Hint.kt",
                contents = """
                @file:OptIn(com.keltam.kore.KoreInternalApi::class)
                package com.keltam.kore.generated

                @com.keltam.kore.KoreModuleHint(id = ":other")
                object KoreModule__capp
                """,
            ),
        ).also(block = ::assertOk)
        val app = compile(
            empty,
            classpath = listOf(element = feature.outputDirectory),
            options = appOptions + mapOf("kore.moduleId" to ":app", "kore.exclude" to ":other"),
        )

        assertFailure(
            result = app,
            expected = "kore.moduleId ':app' entra en conflicto con la pista de ':other'",
        )
    }

    @Test
    fun givenPlainKotlinWithoutOptions_whenCompiled_thenGeneratesNothing() {
        val result = compile(empty)

        assertOk(result = result)
        assertTrue(actual = result.generatedFiles().isEmpty())
    }

    @Test
    fun givenKoreDeclarationWithoutModuleId_whenCompiled_thenReportsMissingId() {
        assertFailure(
            result = compile(notes),
            expected = "Este módulo Gradle usa Kore pero no tiene punto de entrada: pasa kore.moduleId",
        )
    }

    @Test
    fun givenIndirectExclusion_whenCompiled_thenReportsOnlyTheIncludingHint() {
        val a = feature(
            id = ":feature:notes",
            source = notes,
        )
        val b = intermediate(a = a)
        val app = compile(
            empty,
            classpath = listOf(element = b.outputDirectory),
            options = appOptions + ("kore.exclude" to ":feature:notes"),
        )

        assertFailure(
            result = app,
            expected = "kore.exclude no puede quitar :feature:notes mientras se incluya :summary",
        )
        assertEquals(
            expected = 1,
            actual = app.messages.lineSequence().count { "[Kore]" in it },
            message = app.messages,
        )
    }

    @Test
    fun givenDuplicateLocalClientsInDiscoveryApp_whenCompiled_thenReportsTheirFunctionsOncePerDeclaration() {
        val app = compile(
            SourceFile.kotlin(
                name = "Instances.kt",
                contents = """
                package app

                import com.keltam.kore.networking.HttpClientInstance
                import io.ktor.client.HttpClient

                @HttpClientInstance(name = "auth") fun first(): HttpClient = error("Solo se valida el registro")
                @HttpClientInstance(name = "auth") fun second(): HttpClient = error("Solo se valida el registro")
                """,
            ),
            options = appOptions,
        )

        val diagnostic = """El HttpClient con nombre "auth" se declara más de una vez"""
        assertFailure(
            result = app,
            expected = diagnostic,
        )
        val errors = app.messages
            .lineSequence()
            .filter { "[Kore]" in it }
            .toList()
        assertEquals(
            expected = 2,
            actual = errors.size,
            message = app.messages,
        )
        errors.forEach {
            assertContains(
                charSequence = it,
                other = diagnostic,
            )
            assertContains(
                charSequence = it,
                other = "app.first",
            )
            assertContains(
                charSequence = it,
                other = "app.second",
            )
        }
    }

    @Test
    fun givenAnnotatedAppWithFalseAppOption_whenCompiled_thenReportsConflict() {
        val app = SourceFile.kotlin(
            name = "App.kt",
            contents = "package app\n@com.keltam.kore.Kore class App",
        )

        assertFailure(
            result = compile(
                app,
                options = mapOf(pair = "kore.app" to "false"),
            ),
            expected = "kore.app=false no admite un punto de entrada @Kore",
        )
    }

    @Test
    fun givenExplicitFeatureWithIndirectRemoteSource_whenClientIsMissing_thenReportsContract() {
        val network = feature(
            id = ":network",
            source = SourceFile.kotlin(
                name = "Network.kt",
                contents = """
                package network

                import com.keltam.kore.RemoteDS
                import com.keltam.kore.networking.Get
                import com.keltam.kore.networking.NetworkOutput

                @RemoteDS(client = "auth")
                interface AuthRemoteDS {
                    @Get("auth") suspend fun auth(): NetworkOutput<String>
                }
                """,
            ),
        )
        val summary = explicitFeature(
            pkg = "summary",
            classpath = listOf(element = network.outputDirectory),
        )

        assertFailure(
            result = explicitApp(
                modules = "summary.SummaryKore::class",
                summary.outputDirectory,
            ),
            expected = "@RemoteDS network.AuthRemoteDS pide el HttpClient con nombre \"auth\" (de :network)",
        )
    }

    @Test
    fun givenExplicitFeatureWithIndirectInstance_whenAppDeclaresItAgain_thenReportsOriginalId() {
        val network = explicitFeature(
            pkg = "network",
            body = authInstance,
        )
        val summary = explicitFeature(
            pkg = "summary",
            classpath = listOf(element = network.outputDirectory),
        )

        assertFailure(
            result = explicitApp(
                modules = "summary.SummaryKore::class",
                summary.outputDirectory,
                body = authInstance,
            ),
            expected = """El HttpClient con nombre "auth" se declara más de una vez: app.auth, :network""",
        )
    }

    @Test
    fun givenExplicitAppListingDirectAndIndirectFeatures_whenCompiled_thenValidatesInstanceOnce() {
        val network = explicitFeature(
            pkg = "network",
            body = authInstance,
        )
        val summary = explicitFeature(
            pkg = "summary",
            classpath = listOf(element = network.outputDirectory),
        )

        assertOk(
            result = explicitApp(
                modules = "summary.SummaryKore::class, network.NetworkKore::class",
                summary.outputDirectory,
                network.outputDirectory,
            ),
        )
    }

    private fun explicitFeature(
        pkg: String,
        body: String = "",
        classpath: List<File> = emptyList(),
    ): JvmCompilationResult = feature(
        id = ":$pkg",
        source = SourceFile.kotlin(
            name = "Entry.kt",
            contents = """
            package $pkg

            @com.keltam.kore.KoreModule class ${pkg.replaceFirstChar { it.uppercaseChar() }}Kore
            $body
            """,
        ),
        classpath = classpath,
    )

    private fun explicitApp(
        modules: String,
        vararg classpath: File,
        body: String = "",
    ): JvmCompilationResult = compile(
        SourceFile.kotlin(
            name = "App.kt",
            contents = """
            package app

            @com.keltam.kore.Kore(modules = [$modules]) class App
            $body
            """,
        ),
        classpath = classpath.toList(),
    )

    private val authInstance = """
        @com.keltam.kore.networking.HttpClientInstance(name = "auth")
        fun auth(): io.ktor.client.HttpClient = error("Solo se valida el registro")
    """.trimIndent()

    private fun intermediate(a: JvmCompilationResult): JvmCompilationResult = feature(
        id = ":summary",
        source = SourceFile.kotlin(
            name = "Summary.kt",
            contents = """
            package summary

            import com.keltam.kore.Single
            import notes.Notes
            import org.koin.core.Koin

            @Single class Summary

            fun notesName(koin: Koin): String = koin.get<Notes>()::class.simpleName.orEmpty()
            """,
        ),
        classpath = listOf(element = a.outputDirectory),
    )

    private fun discoveryApp(vararg classpath: File): JvmCompilationResult = compile(
        SourceFile.kotlin(
            name = "App.kt",
            contents = """
            package app

            import com.keltam.kore.Single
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

    private fun feature(
        id: String,
        source: SourceFile,
        classpath: List<File> = emptyList(),
    ): JvmCompilationResult = compile(
        source,
        classpath = classpath,
        options = mapOf(pair = "kore.moduleId" to id),
    ).also(block = ::assertOk)

    private fun assertOk(result: JvmCompilationResult) = assertEquals(
        expected = ExitCode.OK,
        actual = result.exitCode,
        message = result.messages,
    )

    private fun assertFailure(
        result: JvmCompilationResult,
        expected: String,
    ) {
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] $expected",
        )
    }

    private val appOptions = mapOf("kore.app" to "true", "kore.package" to "app")
    private val empty = SourceFile.kotlin(
        name = "Empty.kt",
        contents = "package test\nclass Empty",
    )
    private val notes = SourceFile.kotlin(
        name = "Notes.kt",
        contents = "package notes\n@com.keltam.kore.Single class Notes",
    )
}
