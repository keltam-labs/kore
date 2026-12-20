package com.keltam.kore.compiler

import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import java.io.File
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Compiles real code with KSP and the Kore processor against the desktop variant of `kore`. Checks the names
 * promised by annotation KDoc (`dispatch<ViewModel>Intent`, `<Entry>.koinModule`, `<Entry>.koinModules`,
 * `<Entry>Manifest`), the required opt-in, runtime behavior (Koin creates the ViewModel and intents reach each
 * action) and processor diagnostics.
 */
@OptIn(ExperimentalCompilerApi::class)
class KoreProcessorTest {
    @Test
    fun givenGenerationContracts_whenUsedDirectly_thenRequireOptIn() {
        val uses = mapOf(
            "Hint" to "@KoreModuleHint(id = \"test\") object Hint",
            "Manifest" to "@KoreManifest class Manifest",
            "Decoder" to "fun decoder(value: KoreIntentDecoder<UiIntent>) = Unit",
            "Graph" to "fun graph() = koreGraphSpec(\"{}\", emptyMap())",
            "Mcp" to """
                fun start(koin: org.koin.core.Koin) =
                    com.keltam.kore.mcp.startKoreMcp(koin, "app", "1", 1234, "id", "key", true)
            """,
            "App" to "fun app() = koreAppSpec(emptyMap())",
        )
        val sources = uses.map { (name, declaration) ->
            SourceFile.kotlin(
                name = "$name.kt",
                contents = """
                package contracts
                import com.keltam.kore.*
                import com.keltam.kore.navigation.*
                $declaration
            """,
            )
        }
        val result = compile(
            *sources.toTypedArray(),
            classpath = listOf(element = File(System.getProperty("kore.mcp.fixture"))),
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        for (name in uses.keys) {
            assertTrue(
                actual = result.messages.lineSequence().any {
                    "$name.kt" in it && it.contains(
                        other = "Internal Kore API for generated code",
                        ignoreCase = true,
                    )
                },
                message = result.messages,
            )
        }
    }

    @Test
    fun givenPrivateContainer_whenResolvingModel_thenReportsInaccessibleModel() {
        assertError(
            expected = "@KoreModel app.f.Hidden.Vm must be public or internal",
            feature(
                viewModel = """
            private class Hidden {
                @KoreModel class Vm(h: SavedStateHandle) : KoreViewModel<S, I, E>(h, { S() }) {
                    $FULL_COVERAGE
                }
            }
        """,
            ),
        )
    }

    @Test
    fun givenCollidingModels_whenGeneratingDispatch_thenReportsBothWithoutWritingFiles() {
        val result =
            compile(
                feature(
                    viewModel = """
            class Notes {
                @KoreModel class Editor(h: SavedStateHandle) : KoreViewModel<S, I, E>(h, { S() }) {
                    $FULL_COVERAGE
                }
            }
            @KoreModel class NotesEditor(h: SavedStateHandle) : KoreViewModel<S, I, E>(h, { S() }) {
                $FULL_COVERAGE
            }
        """,
                ),
            )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] @KoreModel classes app.f.Notes.Editor, app.f.NotesEditor " +
                "generate the same file NotesEditorDispatch.kt",
        )
        assertTrue(actual = result.generatedFiles().isEmpty())
    }

    @Test
    fun givenContextAction_whenResolvingModel_thenReportsMissingContext() {
        assertError(
            expected = "@Action all does not support context parameters",
            feature(
                actions = """
            context(label: String)
            @Action(I::class) fun all() {}
        """,
            ),
        )
    }

    @Test
    fun givenSameModelNameInTwoPackages_whenReadingDispatches_thenKeepsBothPaths() = assertDispatchPaths(
        first = "notes",
        second = "tasks",
    )

    @Test
    fun givenKotlinInPackageNames_whenReadingDispatches_thenKeepsBothPaths() = assertDispatchPaths(
        first = "a.kotlin.notes",
        second = "b.kotlin.notes",
    )

    private fun assertDispatchPaths(
        first: String,
        second: String,
    ) {
        fun model(pkg: String) = SourceFile.kotlin(
            name = "$pkg.kt",
            contents = """
            package $pkg
            import androidx.lifecycle.SavedStateHandle
            import com.keltam.kore.*
            object State : UiState
            sealed interface Intent : UiIntent
            @KoreModel class Editor(h: SavedStateHandle) : KoreViewModel<State, Intent, UiEffect>(h, { State })
        """,
        )
        val result = compile(
            model(pkg = first),
            model(pkg = second),
            options = mapOf(pair = "kore.moduleId" to "editors"),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        val files = result.generatedFiles()
        for (pkg in listOf(first, second)) {
            assertContains(
                charSequence = files.getValue(
                    key = "${pkg.replace(
                        oldChar = '.',
                        newChar = '/',
                    )}/EditorDispatch.kt",
                ),
                other = "package $pkg",
            )
        }
        val error = kotlin.test.assertFailsWith<IllegalStateException> { result.generatedFilesByName() }
        assertContains(
            charSequence = error.message.orEmpty(),
            other = "EditorDispatch.kt",
        )
    }

    @Test
    fun givenFeature_whenProcessed_thenGeneratesDispatchKoinModuleAndManifest() {
        val result = compile(sessionsFeature, sessionsCheck)

        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        val generated = result.generatedFilesByName()
        assertEquals(
            expected = setOf(
                "SessionViewModelDispatch.kt",
                "SessionsKoreKoin.kt",
                "SessionsKoreManifest.kt",
                "KoreModule_app_x002esessions_x002eSessionsKore.kt",
                "KoreSpec_app_x002esessions_x002eSessionsKore.kt",
            ),
            actual = generated.keys,
        )
        assertContains(
            charSequence = generated.getValue(key = "SessionViewModelDispatch.kt"),
            other = "internal suspend fun dispatchSessionViewModelIntent(",
        )
        assertContains(
            charSequence = generated.getValue(key = "SessionsKoreKoin.kt"),
            other = "public val SessionsKore.koinModule: Module",
        )
        assertContains(
            charSequence = generated.getValue(key = "SessionsKoreManifest.kt"),
            other = "public class SessionsKoreManifest",
        )
    }

    @Test
    fun givenFeature_whenKoinCreatesViewModel_thenEachIntentReachesItsAction() {
        val result = compile(sessionsFeature, sessionsCheck)

        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        assertEquals(
            expected = "SessionUiState(loads=2, removed=[a, b])",
            actual = result.run(className = "app.sessions.SessionsCheck"),
        )
    }

    @Test
    fun givenAppListingFeature_whenProcessed_thenKoinModulesIncludeFeatureModule() {
        val feature = compile(sessionsFeature)
        assertEquals(
            expected = ExitCode.OK,
            actual = feature.exitCode,
            message = feature.messages,
        )

        val app = compile(
            SourceFile.kotlin(
                name = "App.kt",
                contents = """
                package app

                import app.sessions.SessionViewModel
                import app.sessions.SessionUiIntent
                import androidx.lifecycle.SavedStateHandle
                import com.keltam.kore.Kore
                import org.koin.dsl.koinApplication
                import org.koin.dsl.module

                @Kore(modules = [app.sessions.SessionsKore::class])
                internal class AppKore

                object AppCheck {
                    fun run(): String {
                        val modules = AppKore().koinModules
                        val koin = koinApplication { modules(modules + module { factory { SavedStateHandle() } }) }.koin
                        return "${'$'}{modules.size} ${'$'}{koin.get<SessionViewModel>()::class.simpleName}"
                    }
                }
                """,
            ),
            classpath = listOf(element = feature.outputDirectory),
        )

        assertEquals(
            expected = ExitCode.OK,
            actual = app.exitCode,
            message = app.messages,
        )
        assertContains(
            charSequence = app.generatedFilesByName().getValue(key = "AppKoreKoin.kt"),
            other = "internal val AppKore.koinModules: List<Module>",
        )
        assertFalse(actual = "KoreModules.kt" in app.generatedFilesByName())
        assertFalse(actual = "startKore" in app.generatedFilesByName().getValue(key = "AppKoreKoin.kt"))
        assertContains(
            charSequence = app.messages,
            other = "modules and @KoreModule are deprecated",
        )
        assertEquals(
            expected = "2 SessionViewModel",
            actual = app.run(className = "app.AppCheck"),
        )
    }

    @Test
    fun givenConstructorParameters_whenProcessed_thenAsksKoinForEachWithoutDefault() {
        val result = compile(
            feature(
                viewModel = """
                @KoreModel
                class Vm(
                    handle: SavedStateHandle,
                    @Named("baseUrl") val baseUrl: String,
                    val analytics: Analytics?,
                    val seam: Int = 3,
                ) : KoreViewModel<S, I, E>(handle, { S() }) { $FULL_COVERAGE }
                """,
                extra = "annotation class Named(val value: String)\ninterface Analytics",
            ),
        )

        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        val koin = result.generatedFilesByName().getValue(key = "KoreModule_app_x002ef_x002eFKore.kt")
        assertContains(
            charSequence = koin,
            other = "handle = get(),",
        )
        assertContains(
            charSequence = koin,
            other = "baseUrl = get(named(\"baseUrl\")),",
        )
        assertContains(
            charSequence = koin,
            other = "analytics = getOrNull(),",
        )
        assertFalse(
            actual = "seam" in koin,
            message = koin,
        )
    }

    @Test
    fun givenPlainModuleWithId_whenProcessed_thenGeneratesEmptyModule() {
        val result = compile(
            SourceFile.kotlin(
                name = "Plain.kt",
                contents = "package app\n\nclass Plain",
            ),
            options = mapOf(pair = "kore.moduleId" to ":plain"),
        )

        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        val module = result.generatedFilesByName().getValue(key = "KoreModule__cplain.kt")
        assertContains(
            charSequence = module,
            other = "@file:OptIn(KoreInternalApi::class)",
        )
        assertContains(
            charSequence = module,
            other = "public val module: Module = module {}",
        )
    }

    @Test
    fun givenPrivateConstructorAndMissingAction_whenProcessed_thenReportsBothErrors() {
        val result =
            compile(
                feature(
                    viewModel = """
            @KoreModel class Vm private constructor(h: SavedStateHandle) : KoreViewModel<S, I, E>(h, { S() }) {
                @Action(I.A::class, I.G::class) fun a() {}
            }
        """,
                ),
            )

        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] The constructor of @KoreModel app.f.Vm must be public or internal",
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] Missing @Action for intent app.f.I.B in app.f.Vm",
        )
        assertTrue(actual = result.generatedFiles().isEmpty())
    }

    @Test
    fun givenIntentWithoutAction_whenProcessed_thenReportsIt() = assertError(
        expected = "Missing @Action for intent app.f.I.B in app.f.Vm",
        feature(actions = "@Action(I.A::class, I.G::class) fun a() {}"),
    )

    @Test
    fun givenActionCoveredBySealedAction_whenProcessed_thenReportsItAsUnreachable() = assertError(
        expected = "The @Action for app.f.I.C would never be called",
        feature(actions = "$FULL_COVERAGE\n@Action(I.C::class) fun c() {}"),
    )

    @Test
    fun givenIntentWithTwoActions_whenProcessed_thenReportsIt() = assertError(
        expected = "Intent app.f.I.A has multiple @Action handlers in app.f.Vm",
        feature(actions = "$FULL_COVERAGE\n@Action(I.A::class) fun again() {}"),
    )

    @Test
    fun givenInternalAction_whenProcessed_thenReportsIt() = assertError(
        expected = "@Action all must be public",
        feature(actions = "@Action(I::class) internal fun all() {}"),
    )

    @Test
    fun givenParameterNotCommonToItsIntents_whenProcessed_thenReportsIt() = assertError(
        expected = "The parameter of @Action ab must be a common supertype of A, B",
        feature(actions = "@Action(I.A::class, I.B::class) fun ab(intent: I.A) {}\n@Action(I.G::class) fun g() {}"),
    )

    @Test
    fun givenActionOfAnotherIntent_whenProcessed_thenReportsIt() = assertError(
        expected = "app.f.Other.X in @Action x is not an intent of app.f.I",
        feature(
            actions = "$FULL_COVERAGE\n@Action(Other.X::class) fun x() {}",
            extra = "sealed interface Other : UiIntent { data object X : Other }",
        ),
    )

    @Test
    fun givenIntentNotSealed_whenProcessed_thenReportsIt() = assertError(
        expected = "Intent app.f.Plain of app.f.Vm must be sealed",
        feature(
            viewModel = "@KoreModel class Vm(h: SavedStateHandle) : KoreViewModel<S, Plain, E>(h, { S() })",
            extra = "interface Plain : UiIntent",
        ),
    )

    @Test
    fun givenModelNotExtendingKoreViewModel_whenProcessed_thenReportsIt() = assertError(
        expected = "@KoreModel app.f.Vm must extend KoreViewModel",
        feature(viewModel = "@KoreModel class Vm"),
    )

    @Test
    fun givenModelAlsoAnnotatedForKoinAnnotations_whenProcessed_thenReportsIt() = assertError(
        expected = "app.f.Vm has both @KoreModel and @KoinViewModel",
        feature(
            viewModel = "@org.koin.core.annotation.KoinViewModel @KoreModel class Vm(h: SavedStateHandle) : " +
                "KoreViewModel<S, I, E>(h, { S() }) { $FULL_COVERAGE }",
        ),
        SourceFile.kotlin(
            name = "KoinViewModel.kt",
            contents = "package org.koin.core.annotation\nannotation class KoinViewModel",
        ),
    )

    @Test
    fun givenUnresolvedKoinViewModelAnnotation_thenReportsDoubleRegistration() = assertError(
        expected = "app.f.Vm has both @KoreModel and @KoinViewModel",
        feature(
            viewModel = "@KoinViewModel @KoreModel class Vm(h: SavedStateHandle) : " +
                "KoreViewModel<S, I, E>(h, { S() }) { $FULL_COVERAGE }",
        ),
    )

    @Test
    fun givenInvalidModelAlsoRegisteredByKoin_thenSkipsModelResolution() {
        val result = compile(
            feature(viewModel = "@org.koin.android.annotation.KoinViewModel @KoreModel class Vm"),
            SourceFile.kotlin(
                name = "KoinViewModel.kt",
                contents = "package org.koin.android.annotation\nannotation class KoinViewModel",
            ),
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] app.f.Vm has both @KoreModel and @KoinViewModel",
        )
        assertFalse(
            actual = "must extend KoreViewModel" in result.messages,
            message = result.messages,
        )
    }

    @Test
    fun givenPrivateModelConstructor_whenProcessed_thenReportsIt() = assertError(
        expected = "The constructor of @KoreModel app.f.Vm must be public or internal",
        feature(
            viewModel = "@KoreModel class Vm private constructor(h: SavedStateHandle) : " +
                "KoreViewModel<S, I, E>(h, { S() }) { $FULL_COVERAGE }",
        ),
    )

    @Test
    fun givenActionOutsideKoreModel_whenProcessed_thenReportsIt() = assertError(
        expected = "@Action help is outside a class annotated with @KoreModel",
        feature(extra = "class Helper { @Action(I.A::class) fun help() {} }"),
    )

    @Test
    fun givenModelWithoutEntryPoint_whenProcessed_thenReportsIt() = assertError(
        expected = "This Gradle module uses Kore but has no entry point",
        feature(entry = ""),
    )

    @Test
    fun givenTwoEntryPoints_whenProcessed_thenReportsIt() = assertError(
        expected = "A Gradle module has a single entry point (@Kore or @KoreModule), but found 2",
        feature(extra = "@Kore class AppKore"),
    )

    @Test
    fun givenInternalFeatureEntry_whenProcessed_thenReportsIt() = assertError(
        expected = "@KoreModule FKore must be public",
        feature(entry = "@KoreModule internal class FKore"),
    )

    @Test
    fun givenEntryWithConstructorParameters_whenProcessed_thenReportsIt() = assertError(
        expected = "@KoreModule must annotate a concrete, non-generic class with a no-argument constructor",
        feature(entry = "@KoreModule class FKore(val id: Int)"),
    )

    @Test
    fun givenAppListingClassWithoutManifest_whenProcessed_thenReportsIt() = assertError(
        expected = "@Kore lists app.f.NotAFeature, but its manifest was not found (app.f.NotAFeatureManifest)",
        feature(
            entry = "@Kore(modules = [NotAFeature::class]) class AppKore",
            extra = "class NotAFeature",
        ),
    )

    @Test
    fun `dispatches actions with a Navigator with or without an intent`() {
        val result =
            compile(
                feature(
                    actions = """
            @Action(I.A::class, I.B::class, returnsResult = [I.A::class, I.B::class])
            fun ab(intent: I, nav: com.keltam.kore.navigation.Navigator) { nav.back(intent) }
            @Action(I.G::class)
            fun g(nav: com.keltam.kore.navigation.Navigator) { nav.back() }
                    """.trimIndent(),
                ),
            )

        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        val dispatch = result
            .generatedFilesByName()
            .getValue(key = "VmDispatch.kt")
            .replace(
                regex = Regex(pattern = "\\s+"),
                replacement = "",
            )
        assertContains(
            charSequence = dispatch,
            other = "isI.A->viewModel.ab(intent,viewModel.navigatorForAction(",
        )
        assertContains(
            charSequence = dispatch,
            other = "isI.B->viewModel.ab(intent,viewModel.navigatorForAction(",
        )
        assertContains(
            charSequence = dispatch,
            other = "isI.G->viewModel.g(viewModel.navigatorForAction(",
        )
        assertEquals(
            expected = 3,
            actual = Regex(pattern = ",coroutineContext,?\\)").findAll(input = dispatch).count(),
        )
    }

    @Test
    fun `rejects a nullable Navigator`() = assertError(
        expected = "The Navigator of @Action all cannot be nullable",
        feature(actions = "@Action(I::class) fun all(nav: com.keltam.kore.navigation.Navigator?) {}"),
    )

    @Test
    fun `rejects two Navigator parameters`() = assertError(
        expected = "@Action all allows only one Navigator",
        feature(
            actions = """
            @Action(I::class)
            fun all(nav: com.keltam.kore.navigation.Navigator, other: com.keltam.kore.navigation.Navigator) {}
            """.trimIndent(),
        ),
    )

    @Test
    fun `rejects a Navigator before the intent`() = assertError(
        expected = "The Navigator of @Action all must follow the intent",
        feature(
            actions = """
            @Action(I::class)
            fun all(nav: com.keltam.kore.navigation.Navigator, intent: I) {}
            """.trimIndent(),
        ),
    )

    @Test
    fun `rejects a route without Serializable`() = assertError(
        expected = "Route app.f.Route in navigatesTo on @Action all must be @Serializable",
        feature(
            actions = "@Action(I::class, navigatesTo = [Route::class]) fun all() {}",
            extra = "class Route",
        ),
    )

    @Test
    fun `rejects a file-private route`() = assertError(
        expected = "Type app.f.Route for navigatesTo in @Action all " +
            "must be accessible from the generated dispatch code",
        feature(
            actions = "@Action(I::class, navigatesTo = [Route::class]) fun all() {}",
            extra = "@kotlinx.serialization.Serializable private class Route",
        ),
    )

    @Test
    fun `rejects a file-private result`() = assertError(
        expected = "Type app.f.Result for returnsResult in @Action all " +
            "must be accessible from the generated dispatch code",
        feature(
            actions = "@Action(I::class, returnsResult = [Result::class]) fun all() {}",
            extra = "private class Result",
        ),
    )

    @Test
    fun `rejects a public route nested in a private declaration`() = assertError(
        expected = "Type app.f.Routes.Route for navigatesTo in @Action all " +
            "must be accessible from the generated dispatch code",
        feature(
            actions = "@Action(I::class, navigatesTo = [Routes.Route::class]) fun all() {}",
            extra = "private object Routes { @kotlinx.serialization.Serializable class Route }",
        ),
    )

    @Test
    fun `rejects a public result nested in a protected declaration`() = assertError(
        expected = "Type app.f.Vm.Results.Result for returnsResult in @Action all " +
            "must be accessible from the generated dispatch code",
        feature(
            actions = """
                protected class Results { class Result }
                @Action(I::class, returnsResult = [Results.Result::class]) fun all() {}
            """.trimIndent(),
        ),
    )

    private companion object {
        /** Actions covering the entire intent `I` of [feature]. */
        const val FULL_COVERAGE = "@Action(I.A::class, I.B::class) fun ab() {}\n" +
            "@Action(I.G::class) fun g(intent: I.G) {}"

        /**
         * A feature module with intent `I` (`A`, `B` and sealed `G` containing `C`) and a `@KoreModel` named `Vm`.
         * Each test changes the relevant part.
         */
        fun feature(
            actions: String = FULL_COVERAGE,
            viewModel: String = "@KoreModel class Vm(h: SavedStateHandle) : " +
                "KoreViewModel<S, I, E>(h, { S() }) {\n$actions\n}",
            entry: String = "@KoreModule class FKore",
            extra: String = "",
        ): SourceFile = SourceFile.kotlin(
            name = "Feature.kt",
            contents = """
            package app.f

            import androidx.lifecycle.SavedStateHandle
            import com.keltam.kore.*

            $entry

            data class S(val n: Int = 0) : UiState

            sealed interface I : UiIntent {
                data object A : I
                data object B : I
                sealed interface G : I
                data object C : G
            }

            sealed interface E : UiEffect

            $extra

            $viewModel
            """,
        )

        val sessionsFeature = SourceFile.kotlin(
            name = "Sessions.kt",
            contents = """
            package app.sessions

            import androidx.lifecycle.SavedStateHandle
            import com.keltam.kore.*

            @KoreModule
            class SessionsKore

            data class SessionUiState(val loads: Int = 0, val removed: List<String> = emptyList()) : UiState

            sealed interface SessionUiIntent : UiIntent {
                data object Load : SessionUiIntent
                data object Retry : SessionUiIntent
                sealed interface Item : SessionUiIntent { val id: String }
                data class Delete(override val id: String) : Item
                data class Archive(override val id: String) : Item
            }

            sealed interface SessionUiEffect : UiEffect

            @KoreModel
            class SessionViewModel(savedStateHandle: SavedStateHandle) :
                KoreViewModel<SessionUiState, SessionUiIntent, SessionUiEffect>(
                    savedStateHandle,
                    { SessionUiState() },
                ) {

                @Action(SessionUiIntent.Load::class, SessionUiIntent.Retry::class)
                suspend fun load() {
                    setUiState { copy(loads = loads + 1) }
                }

                @Action(SessionUiIntent.Item::class)
                fun remove(intent: SessionUiIntent.Item) {
                    setUiState { copy(removed = removed + intent.id) }
                }
            }
            """,
        )

        /** Creates the ViewModel with the generated Koin module, sends each intent type and returns the state. */
        val sessionsCheck = SourceFile.kotlin(
            name = "SessionsCheck.kt",
            contents = """
            package app.sessions

            import androidx.lifecycle.SavedStateHandle
            import com.keltam.kore.DispatcherProvider
            import com.keltam.kore.KoreDispatchers
            import kotlinx.coroutines.CoroutineDispatcher
            import kotlinx.coroutines.Dispatchers
            import org.koin.dsl.koinApplication
            import org.koin.dsl.module

            object SessionsCheck {
                fun run(): String {
                    val previous = KoreDispatchers.provider
                    // With the unconfined dispatcher each intent runs inside execUiIntent.
                    KoreDispatchers.provider = object : DispatcherProvider {
                        override val main: CoroutineDispatcher = Dispatchers.Unconfined
                    }
                    try {
                        val koin = koinApplication {
                            modules(module { factory { SavedStateHandle() } }, SessionsKore().koinModule)
                        }.koin
                        val viewModel = koin.get<SessionViewModel>()
                        viewModel.execUiIntent(SessionUiIntent.Load)
                        viewModel.execUiIntent(SessionUiIntent.Retry)
                        viewModel.execUiIntent(SessionUiIntent.Delete("a"))
                        viewModel.execUiIntent(SessionUiIntent.Archive("b"))
                        return viewModel.uiState.toString()
                    } finally {
                        KoreDispatchers.provider = previous
                    }
                }
            }
            """,
        )
    }
}
