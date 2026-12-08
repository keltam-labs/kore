package com.gucodero.kore.compiler

import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Compila código real con KSP y el procesador de Kore, contra el `kore` de este repo (su variante de escritorio).
 * Comprueba los nombres que prometen los KDoc de las anotaciones (`dispatch<ViewModel>Intent`, `<Entrada>.koinModule`,
 * `<Entrada>.koinModules`, `<Entrada>Manifest`), que el código generado compila con el opt-in que pide `kore`, que
 * funciona al correr (Koin crea el ViewModel y sus intents llegan a cada `@Action`) y los errores del procesador.
 */
@OptIn(ExperimentalCompilerApi::class)
class KoreProcessorTest {

    @Test
    fun givenFeature_whenProcessed_thenGeneratesDispatchKoinModuleAndManifest() {
        val result = compile(sessionsFeature, sessionsCheck)

        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        val generated = result.generatedFiles()
        assertEquals(
            setOf(
                "SessionViewModelDispatch.kt", "SessionsKoreKoin.kt", "SessionsKoreManifest.kt",
                "KoreModule_app_x002esessions_x002eSessionsKore.kt", "KoreSpec_app_x002esessions_x002eSessionsKore.kt",
            ),
            generated.keys,
        )
        assertContains(generated.getValue("SessionViewModelDispatch.kt"), "internal suspend fun dispatchSessionViewModelIntent(")
        assertContains(generated.getValue("SessionsKoreKoin.kt"), "public val SessionsKore.koinModule: Module")
        assertContains(generated.getValue("SessionsKoreManifest.kt"), "public class SessionsKoreManifest")
    }

    @Test
    fun givenFeature_whenKoinCreatesViewModel_thenEachIntentReachesItsAction() {
        val result = compile(sessionsFeature, sessionsCheck)

        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        assertEquals("SessionUiState(loads=2, removed=[a, b])", result.run("app.sessions.SessionsCheck"))
    }

    @Test
    fun givenAppListingFeature_whenProcessed_thenKoinModulesIncludeFeatureModule() {
        val feature = compile(sessionsFeature)
        assertEquals(ExitCode.OK, feature.exitCode, feature.messages)

        val app = compile(
            SourceFile.kotlin(
                "App.kt",
                """
                package app

                import app.sessions.SessionViewModel
                import app.sessions.SessionUiIntent
                import androidx.lifecycle.SavedStateHandle
                import com.gucodero.kore.Kore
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
            classpath = listOf(feature.outputDirectory),
        )

        assertEquals(ExitCode.OK, app.exitCode, app.messages)
        assertContains(app.generatedFiles().getValue("AppKoreKoin.kt"), "internal val AppKore.koinModules: List<Module>")
        assertFalse("KoreModules.kt" in app.generatedFiles())
        assertFalse("startKore" in app.generatedFiles().getValue("AppKoreKoin.kt"))
        assertContains(app.messages, "modules y @KoreModule están obsoletos")
        assertEquals("2 SessionViewModel", app.run("app.AppCheck"))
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

        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        val koin = result.generatedFiles().getValue("KoreModule_app_x002ef_x002eFKore.kt")
        assertContains(koin, "handle = get(),")
        assertContains(koin, "baseUrl = get(named(\"baseUrl\")),")
        assertContains(koin, "analytics = getOrNull(),")
        assertFalse("seam" in koin, koin)
    }

    @Test
    fun givenPlainModuleWithId_whenProcessed_thenGeneratesEmptyModule() {
        val result = compile(
            SourceFile.kotlin("Plain.kt", "package app\n\nclass Plain"),
            options = mapOf("kore.moduleId" to ":plain"),
        )

        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        assertContains(result.generatedFiles().getValue("KoreModule__cplain.kt"), "public val module: Module = module {}")
    }

    @Test
    fun givenIntentWithoutAction_whenProcessed_thenReportsIt() =
        assertError("Falta la @Action del intent app.f.I.B en app.f.Vm", feature(actions = "@Action(I.A::class, I.G::class) fun a() {}"))

    @Test
    fun givenActionCoveredBySealedAction_whenProcessed_thenReportsItAsUnreachable() =
        assertError(
            "La @Action de app.f.I.C nunca se llamaría",
            feature(actions = "$FULL_COVERAGE\n@Action(I.C::class) fun c() {}"),
        )

    @Test
    fun givenIntentWithTwoActions_whenProcessed_thenReportsIt() =
        assertError(
            "El intent app.f.I.A tiene más de una @Action en app.f.Vm",
            feature(actions = "$FULL_COVERAGE\n@Action(I.A::class) fun again() {}"),
        )

    @Test
    fun givenInternalAction_whenProcessed_thenReportsIt() =
        assertError("La @Action all debe ser pública", feature(actions = "@Action(I::class) internal fun all() {}"))

    @Test
    fun givenParameterNotCommonToItsIntents_whenProcessed_thenReportsIt() =
        assertError(
            "El parámetro de la @Action ab debe ser un supertipo común de A, B",
            feature(actions = "@Action(I.A::class, I.B::class) fun ab(intent: I.A) {}\n@Action(I.G::class) fun g() {}"),
        )

    @Test
    fun givenActionOfAnotherIntent_whenProcessed_thenReportsIt() =
        assertError(
            "app.f.Other.X en la @Action x no es un intent de app.f.I",
            feature(actions = "$FULL_COVERAGE\n@Action(Other.X::class) fun x() {}", extra = "sealed interface Other : UiIntent { data object X : Other }"),
        )

    @Test
    fun givenIntentNotSealed_whenProcessed_thenReportsIt() =
        assertError(
            "El intent app.f.Plain de app.f.Vm debe ser sealed",
            feature(
                viewModel = "@KoreModel class Vm(h: SavedStateHandle) : KoreViewModel<S, Plain, E>(h, { S() })",
                extra = "interface Plain : UiIntent",
            ),
        )

    @Test
    fun givenModelNotExtendingKoreViewModel_whenProcessed_thenReportsIt() =
        assertError("@KoreModel app.f.Vm debe extender KoreViewModel", feature(viewModel = "@KoreModel class Vm"))

    @Test
    fun givenModelAlsoAnnotatedForKoinAnnotations_whenProcessed_thenReportsIt() =
        assertError(
            "app.f.Vm tiene @KoreModel y @KoinViewModel",
            feature(
                viewModel = "@org.koin.core.annotation.KoinViewModel @KoreModel class Vm(h: SavedStateHandle) : KoreViewModel<S, I, E>(h, { S() }) { $FULL_COVERAGE }",
            ),
            SourceFile.kotlin("KoinViewModel.kt", "package org.koin.core.annotation\nannotation class KoinViewModel"),
        )

    @Test
    fun givenUnresolvedKoinViewModelAnnotation_thenReportsDoubleRegistration() =
        assertError(
            "app.f.Vm tiene @KoreModel y @KoinViewModel",
            feature(
                viewModel = "@KoinViewModel @KoreModel class Vm(h: SavedStateHandle) : KoreViewModel<S, I, E>(h, { S() }) { $FULL_COVERAGE }",
            ),
        )

    @Test
    fun givenInvalidModelAlsoRegisteredByKoin_thenSkipsModelResolution() {
        val result = compile(
            feature(viewModel = "@org.koin.android.annotation.KoinViewModel @KoreModel class Vm"),
            SourceFile.kotlin("KoinViewModel.kt", "package org.koin.android.annotation\nannotation class KoinViewModel"),
        )
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        assertContains(result.messages, "[Kore] app.f.Vm tiene @KoreModel y @KoinViewModel")
        assertFalse("debe extender KoreViewModel" in result.messages, result.messages)
    }

    @Test
    fun givenPrivateModelConstructor_whenProcessed_thenReportsIt() =
        assertError(
            "El constructor de @KoreModel app.f.Vm debe ser público o internal",
            feature(viewModel = "@KoreModel class Vm private constructor(h: SavedStateHandle) : KoreViewModel<S, I, E>(h, { S() }) { $FULL_COVERAGE }"),
        )

    @Test
    fun givenActionOutsideKoreModel_whenProcessed_thenReportsIt() =
        assertError(
            "La @Action help no está en una clase con @KoreModel",
            feature(extra = "class Helper { @Action(I.A::class) fun help() {} }"),
        )

    @Test
    fun givenModelWithoutEntryPoint_whenProcessed_thenReportsIt() =
        assertError("Este módulo Gradle usa Kore pero no tiene punto de entrada", feature(entry = ""))

    @Test
    fun givenTwoEntryPoints_whenProcessed_thenReportsIt() =
        assertError("Un módulo Gradle tiene un solo punto de entrada (@Kore o @KoreModule), pero hay 2", feature(extra = "@Kore class AppKore"))

    @Test
    fun givenInternalFeatureEntry_whenProcessed_thenReportsIt() =
        assertError("@KoreModule FKore debe ser pública", feature(entry = "@KoreModule internal class FKore"))

    @Test
    fun givenEntryWithConstructorParameters_whenProcessed_thenReportsIt() =
        assertError("@KoreModule va sobre una clase concreta, no genérica, con un constructor sin parámetros", feature(entry = "@KoreModule class FKore(val id: Int)"))

    @Test
    fun givenAppListingClassWithoutManifest_whenProcessed_thenReportsIt() =
        assertError(
            "@Kore lista app.f.NotAFeature, pero no se encuentra su manifiesto (app.f.NotAFeatureManifest)",
            feature(entry = "@Kore(modules = [NotAFeature::class]) class AppKore", extra = "class NotAFeature"),
        )

    @Test
    fun `genera el despacho con Navigator para acciones con y sin intent`() {
        val result = compile(feature(actions = """
            @Action(I.A::class, I.B::class, returnsResult = [I.A::class, I.B::class])
            fun ab(intent: I, nav: com.gucodero.kore.navigation.Navigator) { nav.back(intent) }
            @Action(I.G::class)
            fun g(nav: com.gucodero.kore.navigation.Navigator) { nav.back() }
        """.trimIndent()))

        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        val dispatch = result.generatedFiles().getValue("VmDispatch.kt").replace(Regex("\\s+"), "")
        assertContains(dispatch, "isI.A->viewModel.ab(intent,viewModel.navigatorForAction(")
        assertContains(dispatch, "isI.B->viewModel.ab(intent,viewModel.navigatorForAction(")
        assertContains(dispatch, "isI.G->viewModel.g(viewModel.navigatorForAction(")
        assertEquals(3, Regex(",coroutineContext,?\\)").findAll(dispatch).count())
    }

    @Test
    fun `rechaza un Navigator anulable`() =
        assertError("El Navigator de la @Action all no puede ser anulable",
            feature(actions = "@Action(I::class) fun all(nav: com.gucodero.kore.navigation.Navigator?) {}"))

    @Test
    fun `rechaza dos parámetros Navigator`() =
        assertError("La @Action all admite un solo Navigator", feature(actions = """
            @Action(I::class)
            fun all(nav: com.gucodero.kore.navigation.Navigator, other: com.gucodero.kore.navigation.Navigator) {}
        """.trimIndent()))

    @Test
    fun `rechaza un Navigator antes del intent`() =
        assertError("El Navigator de la @Action all debe ir después del intent", feature(actions = """
            @Action(I::class)
            fun all(nav: com.gucodero.kore.navigation.Navigator, intent: I) {}
        """.trimIndent()))

    @Test
    fun `rechaza una ruta declarada sin Serializable`() =
        assertError("La ruta app.f.Route de navigatesTo en la @Action all debe ser @Serializable",
            feature(actions = "@Action(I::class, navigatesTo = [Route::class]) fun all() {}", extra = "class Route"))

    @Test
    fun `rechaza una ruta privada de archivo`() =
        assertError(
            "El tipo app.f.Route de navigatesTo en la @Action all debe ser accesible desde el despacho generado",
            feature(
                actions = "@Action(I::class, navigatesTo = [Route::class]) fun all() {}",
                extra = "@kotlinx.serialization.Serializable private class Route",
            ),
        )

    @Test
    fun `rechaza un resultado privado de archivo`() =
        assertError(
            "El tipo app.f.Result de returnsResult en la @Action all debe ser accesible desde el despacho generado",
            feature(
                actions = "@Action(I::class, returnsResult = [Result::class]) fun all() {}",
                extra = "private class Result",
            ),
        )

    @Test
    fun `rechaza una ruta pública dentro de una declaración privada`() =
        assertError(
            "El tipo app.f.Routes.Route de navigatesTo en la @Action all debe ser accesible desde el despacho generado",
            feature(
                actions = "@Action(I::class, navigatesTo = [Routes.Route::class]) fun all() {}",
                extra = "private object Routes { @kotlinx.serialization.Serializable class Route }",
            ),
        )

    @Test
    fun `rechaza un resultado público dentro de una declaración protegida`() =
        assertError(
            "El tipo app.f.Vm.Results.Result de returnsResult en la @Action all debe ser accesible desde el despacho generado",
            feature(actions = """
                protected class Results { class Result }
                @Action(I::class, returnsResult = [Results.Result::class]) fun all() {}
            """.trimIndent()),
        )

    private companion object {
        /** Las `@Action` que cubren todo el intent `I` de [feature]. */
        const val FULL_COVERAGE = "@Action(I.A::class, I.B::class) fun ab() {}\n@Action(I.G::class) fun g(intent: I.G) {}"

        /**
         * Una feature con el intent `I` (`A`, `B` y el sealed `G` con `C`) y un `@KoreModel` `Vm`; cada test cambia lo
         * que prueba.
         */
        fun feature(
            actions: String = FULL_COVERAGE,
            viewModel: String = "@KoreModel class Vm(h: SavedStateHandle) : KoreViewModel<S, I, E>(h, { S() }) {\n$actions\n}",
            entry: String = "@KoreModule class FKore",
            extra: String = "",
        ): SourceFile = SourceFile.kotlin(
            "Feature.kt",
            """
            package app.f

            import androidx.lifecycle.SavedStateHandle
            import com.gucodero.kore.*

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
            "Sessions.kt",
            """
            package app.sessions

            import androidx.lifecycle.SavedStateHandle
            import com.gucodero.kore.*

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
                KoreViewModel<SessionUiState, SessionUiIntent, SessionUiEffect>(savedStateHandle, { SessionUiState() }) {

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

        /** Crea el ViewModel con el módulo de Koin generado, le manda un intent de cada tipo y devuelve su estado. */
        val sessionsCheck = SourceFile.kotlin(
            "SessionsCheck.kt",
            """
            package app.sessions

            import androidx.lifecycle.SavedStateHandle
            import com.gucodero.kore.DispatcherProvider
            import com.gucodero.kore.KoreDispatchers
            import kotlinx.coroutines.CoroutineDispatcher
            import kotlinx.coroutines.Dispatchers
            import org.koin.dsl.koinApplication
            import org.koin.dsl.module

            object SessionsCheck {
                fun run(): String {
                    val previous = KoreDispatchers.provider
                    // Sin confinar, cada intent corre dentro de execUiIntent.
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
