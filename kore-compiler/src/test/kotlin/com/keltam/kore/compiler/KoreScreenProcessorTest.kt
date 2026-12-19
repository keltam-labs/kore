package com.keltam.kore.compiler

import androidx.compose.compiler.plugins.kotlin.ComposePluginRegistrar
import androidx.compose.runtime.Composable
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.KoreModuleHint
import com.keltam.kore.KoreViewModel
import com.tschuchort.compiletesting.JvmCompilationResult
import com.tschuchort.compiletesting.KotlinCompilation.ExitCode
import com.tschuchort.compiletesting.SourceFile
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.kotlin.compiler.plugin.ExperimentalCompilerApi
import org.jetbrains.kotlinx.serialization.compiler.extensions.SerializationComponentRegistrar
import org.koin.core.module.Module
import org.koin.viewmodel.factory.KoinViewModelFactory
import java.io.File
import java.net.URLClassLoader
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalCompilerApi::class, KoreInternalApi::class)
class KoreScreenProcessorTest {
    @Test
    fun givenContextComposables_whenResolvingNavigation_thenRejectsScreenAndShell() {
        val result =
            module(
                id = "pantallas",
                source = source(
                    pkg = "demo",
                    extra = """
            object Marco : KoreShellKey
            context(label: String)
            @KoreShell(Marco::class) @Composable fun marco(content: @Composable () -> Unit) { content() }
            context(label: String)
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen() {}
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
            other = "[Kore] @KoreScreen no admite parámetros de contexto",
        )
        assertContains(
            charSequence = result.messages,
            other = "[Kore] @KoreShell no admite parámetros de contexto",
        )
    }

    @Test
    fun givenScreens_whenCompiledWithDriver_thenRegistersDriverAndEncoderAndKeepsExclusions() {
        val fixture =
            source(
                pkg = "demo",
                extra = """
            @Serializable data class EstadoVisible(val count: Int = 0) : UiState
            @Serializable sealed interface IntentVisible : UiIntent {
                @Serializable data object Privado : IntentVisible
            }
            @KoreModel class VisibleViewModel(handle: SavedStateHandle) :
                KoreViewModel<EstadoVisible, IntentVisible, UiEffect>(handle, { EstadoVisible() }) {
                @Action(IntentVisible.Privado::class, driver = false)
                fun privado() {}
            }
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun VisibleScreen() {}
            @Serializable object RutaSinEstado
            @KoreScreen(RutaSinEstado::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun InicioScreen() {}
            @Serializable object RutaPrivada
            @KoreScreen(RutaPrivada::class, deepLink = KoreScreen.NO_LINK, driver = false)
            @Composable fun PrivadaScreen() {}
            @KoreModel class PrivadaViewModel(handle: SavedStateHandle) :
                KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })
        """,
            )

        fun compileFixture(classpath: List<File> = emptyList()) = compile(
            fixture,
            classpath = classpath,
            options = mapOf("kore.moduleId" to "driverfixture", "kore.app" to "true", "kore.package" to "demo"),
        ) { compilerPluginRegistrars = listOf(SerializationComponentRegistrar(), ComposePluginRegistrar()) }

        val without = compileFixture()
        val with = compileFixture(classpath = listOf(element = File(System.getProperty("kore.driver.fixture"))))
        val warning = "[Kore] El UiState de la pantalla no es @Serializable: el driver solo publica su forma."
        assertEquals(
            expected = ExitCode.OK,
            actual = without.exitCode,
            message = without.messages,
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = with.exitCode,
            message = with.messages,
        )
        assertFalse(actual = without.messages.contains(other = warning))
        assertEquals(
            expected = 1,
            actual = with.messages.lineSequence().count { warning in it },
            message = with.messages,
        )
        val baseline = without.generatedFilesByName()
        val changed = with.generatedFilesByName().filter { (name, code) -> baseline[name] != code }
        val module = "KoreModule_driverfixture.kt"
        assertEquals(
            expected = setOf(module, "KoreModules.kt"),
            actual = changed.keys,
        )
        assertFalse(actual = "KoreNavigation" in baseline.getValue(key = module))
        assertContains(
            charSequence = changed.getValue(key = module),
            other = "single { KoreNavigation() }",
        )
        assertFalse(actual = baseline.values.any { "KoreDriver" in it || "bindDriverState" in it })
        assertContains(
            charSequence = changed.getValue(key = module),
            other = "val stateJson = Json { encodeDefaults = true }; " +
                "it.bindDriverState { state -> stateJson.encodeToString(state) }",
        )
        assertContains(
            charSequence = changed.getValue(key = module),
            other = "single { KoreDriver(get(), koreSpec, getOrNull<KoreDriverPolicy>()) }",
        )
        assertContains(
            charSequence = changed.getValue(key = "KoreModules.kt"),
            other = "KoreModule_driverfixture.module",
        )
        val spec = with.generatedFilesByName().getValue(key = "KoreSpec_driverfixture.kt")
        assertEquals(
            expected = 2,
            actual = Regex(pattern = """driver[^a-zA-Z]+false""").findAll(input = spec).count(),
        )
    }

    @Test
    fun givenExternalViewModelWithoutDriver_whenCompilingScreen_thenWarnsAboutStatePublishing() {
        val models =
            module(
                id = "models",
                source = source(
                    pkg = "models",
                    extra = """
            @Serializable data class EstadoExterno(val count: Int = 0) : UiState
            sealed interface IntentExterno : UiIntent
            @KoreModel class ExternoViewModel(handle: SavedStateHandle) :
                KoreViewModel<EstadoExterno, IntentExterno, UiEffect>(handle, { EstadoExterno() })
        """,
                ),
            )
        val screens =
            module(
                id = "screens",
                source = SourceFile.kotlin(
                    name = "Externo.kt",
                    contents = """
            package models
            import androidx.compose.runtime.Composable
            import com.keltam.kore.KoreScreen
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun ExternoScreen() {}
        """,
                ),
                classpath = listOf(models.outputDirectory, File(System.getProperty("kore.driver.fixture"))),
            )

        assertEquals(
            expected = ExitCode.OK,
            actual = screens.exitCode,
            message = screens.messages,
        )
        assertContains(
            charSequence = screens.messages,
            other = "Ese módulo necesita kore-driver para publicar el estado.",
        )
    }

    @Test
    fun givenRemovedModelDescription_whenCompiled_thenKotlinRejectsTheArgument() {
        val result =
            module(
                id = "pantallas",
                source = source(
                    pkg = "demo",
                    extra = """
            @KoreModel(description = "Anterior")
            class ModeloAntiguo(handle: SavedStateHandle) :
                KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })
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
            other = "'description'",
        )
    }

    @Test
    fun givenDefaultAndExplicitGraphs_whenGeneratingSpec_thenUsesRouteDescription() {
        val result =
            module(
                id = "pantallas",
                source = source(
                    pkg = "demo",
                    routeDescription = "Descripción de la pantalla",
                    extra = """
            @KoreScreen(route = Ruta::class, deepLink = "demo/ruta/{id}")
            @Composable fun InicioScreen(title: String = "") {}
            @KoreScreen(ZOtra::class, Secundario::class, kind = DestinationKind.Dialog)
            @Composable fun DialogoScreen() {}
            @KoreModel class DialogoViewModel(handle: SavedStateHandle) :
                KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })
            @Serializable @SerialName("otra") object ZOtra
            @Serializable object Hoja
            @KoreScreen(Hoja::class, Secundario::class, kind = DestinationKind.BottomSheet)
            @Composable fun HojaScreen() {}
            @KoreModel class HojaViewModel(handle: SavedStateHandle) :
                KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })
            object Sesion : KoreGuardKey
            object Marco : KoreShellKey
            object Otro {
                object Sesion : KoreGuardKey
                object Marco : KoreShellKey
            }
            @KoreGuard(Sesion::class)
            class GuardPrincipal : Guard {
                override suspend fun check(route: Any): GuardResult = GuardResult.Allow
            }
            @KoreGuard(Otro.Sesion::class)
            class OtroGuard : Guard {
                override suspend fun check(route: Any): GuardResult = GuardResult.Allow
            }
            @KoreShell(Marco::class)
            @Composable fun marco(content: @Composable () -> Unit, title: String = "") { content() }
            @KoreShell(Otro.Marco::class)
            @Composable fun otroMarco(content: @Composable () -> Unit) { content() }
            object Panel : KoreHostKey
            object Giro : KoreTransitionKey
            @KoreTransition(Giro::class)
            object AnimacionGiro : NavTransition
            object Secundario : KoreGraph(
                listOf(Sesion, Otro.Sesion), Marco, transition = Fade, host = Panel, compactHost = MainHost,
            )
            @Serializable object Redundante
            @InShell(Marco::class)
            @WithTransition(Fade::class)
            @KoreScreen(Redundante::class, Secundario::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun RedundanteScreen() {}
            @KoreModel class RedundanteViewModel(handle: SavedStateHandle) :
                KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })
            object Tercero : KoreGraph(shell = Otro.Marco)
            @Serializable object Respaldo
            @NoShell
            @WithTransition(Giro::class)
            @KoreScreen(Respaldo::class, Tercero::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun RespaldoScreen() {}

            object Consulta {
                fun run(): String {
                    val fragment = com.keltam.kore.generated.KoreDestinations_pantallas
                    val registry = KoreDestinationRegistry(
                        fragment.destinations,
                        fragment.bindings.filterIsInstance<KoreShellEntry>(),
                        fragment.bindings.filterIsInstance<KoreTransitionEntry>(),
                        fragment.bindings.filterIsInstance<KoreGuardEntry>(),
                    )
                    check(registry.destinations.single { it.route == Respaldo::class }.shell == null)
                    check(registry.resolveRoute("demo.Ruta", "{}") == KoreNavigationResult.Navigated(Ruta()))
                    val error =
                        registry.resolveRoute("demo.Ruta", "{\"id\":0}") as KoreNavigationResult.InvalidArguments
                    check(error.violations.single().field == "/id")
                    return com.keltam.kore.generated.KoreSpec_pantallas.json
                }
            }
        """,
                ),
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        val spec = Json
            .parseToJsonElement(string = result.run(className = "demo.Consulta"))
            .jsonObject
            .getValue(key = "modules")
            .jsonArray
            .single()
            .jsonObject
        val screens = spec.getValue(key = "screens").jsonArray.map { it.jsonObject }
        val dialog = screens.single { it.getValue(key = "kind").jsonPrimitive.content == "Dialog" }
        val sheet = screens.single { it.getValue(key = "kind").jsonPrimitive.content == "BottomSheet" }
        assertFalse(actual = "deepLink" in sheet)
        val normal = screens.single {
            it.getValue(key = "graph").jsonPrimitive.content ==
                "com.keltam.kore.navigation.Main"
        }
        assertEquals(
            expected = "demo.InicioViewModel",
            actual = normal.string(key = "viewModel"),
        )
        assertEquals(
            expected = "Descripción de la pantalla",
            actual = normal.string(key = "description"),
        )
        assertEquals(
            expected = normal["description"],
            actual = normal.getValue(key = "inputSchema").jsonObject["description"],
        )
        assertEquals(
            expected = "demo.DialogoViewModel",
            actual = dialog.string(key = "viewModel"),
        )
        assertEquals(
            expected = "demo.HojaViewModel",
            actual = sheet.string(key = "viewModel"),
        )
        assertEquals(
            expected = "",
            actual = dialog.string(key = "description"),
        )
        assertEquals(
            expected = "demo.Secundario",
            actual = dialog.getValue(key = "graph").jsonPrimitive.content,
        )
        assertEquals(
            expected = "otra",
            actual = dialog
                .getValue(key = "route")
                .jsonObject
                .getValue(key = "type")
                .jsonPrimitive.content,
        )
        assertEquals(
            expected = "com.keltam.kore.navigation.Main",
            actual = normal.getValue(key = "graph").jsonPrimitive.content,
        )
        val models = spec
            .getValue(key = "viewModels")
            .jsonArray
            .map { it.jsonObject }
            .associate {
                it.getValue(key = "name").jsonPrimitive.content to
                    it.getValue(key = "description").jsonPrimitive.content
            }
        assertEquals(
            expected = "Descripción de la pantalla",
            actual = models["demo.InicioViewModel"],
        )
        assertEquals(
            expected = "",
            actual = models["demo.RespaldoViewModel"],
        )
        val graphs = spec
            .getValue(key = "graphs")
            .jsonArray
            .map { it.jsonObject }
            .associateBy { it.getValue(key = "name").jsonPrimitive.content }
        val graph = graphs.getValue(key = "demo.Secundario")
        assertEquals(
            expected = "demo.Marco",
            actual = graph.getValue(key = "shell").jsonPrimitive.content,
        )
        assertEquals(
            expected = "demo.Panel",
            actual = graph.getValue(key = "host").jsonPrimitive.content,
        )
        assertEquals(
            expected = "com.keltam.kore.navigation.MainHost",
            actual = graph.getValue(key = "compactHost").jsonPrimitive.content,
        )
        assertEquals(
            expected = "com.keltam.kore.navigation.Fade",
            actual = graph.getValue(key = "transition").jsonPrimitive.content,
        )
        assertEquals(
            expected = "demo/ruta/{id}",
            actual = normal.getValue(key = "deepLink").jsonPrimitive.content,
        )
        assertFalse(actual = "deepLink" in dialog)
        assertFalse(actual = "shell" in dialog)
        assertFalse(actual = "transition" in dialog)
        val redundant = screens.single {
            it
                .getValue(key = "route")
                .jsonObject
                .getValue(key = "name")
                .jsonPrimitive.content ==
                "demo.Redundante"
        }
        assertFalse(actual = "deepLink" in redundant)
        assertFalse(actual = "shell" in redundant)
        assertFalse(actual = "transition" in redundant)
        val noShell = screens.single { it.getValue(key = "graph").jsonPrimitive.content == "demo.Tercero" }
        assertEquals(
            expected = JsonNull,
            actual = noShell["shell"],
        )
        assertEquals(
            expected = "demo.Giro",
            actual = noShell.getValue(key = "transition").jsonPrimitive.content,
        )
        assertEquals(
            expected = listOf("demo.Sesion", "demo.Otro.Sesion"),
            actual = graph.getValue(key = "guards").jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(
            expected = "demo.Otro.Marco",
            actual = graphs
                .getValue(key = "demo.Tercero")
                .getValue(key = "shell")
                .jsonPrimitive.content,
        )
        val shells = spec.getValue(key = "shells").jsonArray.map { it.jsonObject }.associate {
            it.getValue(key = "key").jsonPrimitive.content to it.getValue(key = "function").jsonPrimitive.content
        }
        assertEquals(
            expected = mapOf("demo.Marco" to "demo.marco", "demo.Otro.Marco" to "demo.otroMarco"),
            actual = shells,
        )
        val destinations = result.generatedFilesByName().getValue(key = "KoreDestinations_pantallas.kt")
        assertContains(
            charSequence = destinations,
            other = "koreDestination<Ruta, InicioViewModel>",
        )
        assertContains(
            charSequence = destinations,
            other = "InicioScreen()",
        )
    }

    @Test
    fun givenMissingNavigation_whenCompiling_thenPublishesSpecAndWarns() {
        val result = compile(
            SourceFile.kotlin(
                name = "Pantalla.kt",
                contents = """
                package simple
                import androidx.compose.runtime.Composable
                import androidx.lifecycle.SavedStateHandle
                import com.keltam.kore.*
                import kotlinx.serialization.Serializable

                @Serializable object Ruta
                object Estado : UiState
                sealed interface Intent : UiIntent
                @KoreModel
                class InicioViewModel(handle: SavedStateHandle) :
                    KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })
                @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen() {}
                """.trimIndent(),
            ),
            classpath = listOf(
                KoreModuleHint::class.java,
                Module::class.java,
                KoreViewModel::class.java,
                SavedStateHandle::class.java,
                ViewModel::class.java,
                Composable::class.java,
                Serializable::class.java,
                KoinViewModelFactory::class.java,
                Json::class.java,
                kotlinx.coroutines.flow.Flow::class.java,
            ).map {
                File(
                    it.protectionDomain.codeSource.location
                        .toURI(),
                )
            }.distinct(),
            inheritClassPath = false,
            options = mapOf(pair = "kore.moduleId" to "simple"),
        ) {
            compilerPluginRegistrars = listOf(SerializationComponentRegistrar(), ComposePluginRegistrar())
        }
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = "Falta kore-navigation",
        )
        assertContains(
            charSequence = result.generatedFilesByName().getValue(key = "KoreSpec_simple.kt"),
            other = "simple.Ruta",
        )
        assertFalse(actual = "KoreDestinations_simple.kt" in result.generatedFilesByName())
    }

    @Test
    fun givenOverloadedScreen_whenResolvingScreen_thenRejectsAmbiguousCall() = errorEnPantalla(
        message = "[Kore] @KoreScreen tiene sobrecargas",
        extra = """
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun InicioScreen(title: String = "") {}
            @Composable fun InicioScreen() {}
        """,
    )

    @Test
    fun givenMissingSuffix_whenResolvingScreen_thenRequiresScreenName() = errorEnPantalla(
        message = "[Kore] @KoreScreen requiere un nombre con el formato <X>Screen",
        extra = """
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun Inicio() {}
        """,
    )

    @Test
    fun givenEmptyBase_whenResolvingScreen_thenRequiresNonEmptyBase() = errorEnPantalla(
        message = "con una base no vacía",
        extra = """
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun Screen() {}
        """,
    )

    @Test
    fun givenMissingModel_whenResolvingScreen_thenNamesExpectedClass() = errorEnPantalla(
        message = "[Kore] No se encontró demo.AusenteViewModel",
        extra = """
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun AusenteScreen() {}
        """,
    )

    @Test
    fun givenModelParameter_whenResolvingScreen_thenExplainsNameLookup() = errorEnPantalla(
        message = "[Kore] @KoreScreen no admite parámetros KoreViewModel. El ViewModel se resuelve por nombre",
        extra = """
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun InicioScreen(model: InicioViewModel) {}
        """,
    )

    @Test
    fun givenTwoModelParameters_whenResolvingScreen_thenRejectsBoth() = errorEnPantalla(
        message = "[Kore] @KoreScreen no admite parámetros KoreViewModel",
        extra = """
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun InicioScreen(a: InicioViewModel, b: InicioViewModel) {}
        """,
    )

    @Test
    fun givenOptionalNullableModel_whenResolvingScreen_thenRejectsParameter() = errorEnPantalla(
        message = "El ViewModel se resuelve por nombre",
        extra = """
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun InicioScreen(model: InicioViewModel? = null) {}
        """,
    )

    @Test
    fun givenUnannotatedModel_whenResolvingScreen_thenRequiresKoreModel() = errorEnPantalla(
        message = "[Kore] Falta @KoreModel en demo.SinRegistroViewModel",
        extra = """
            class SinRegistroViewModel(handle: SavedStateHandle) :
                KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun SinRegistroScreen() {}
        """,
    )

    @Test
    fun givenAbstractModel_whenResolvingScreen_thenRequiresConcreteClass() = errorEnPantalla(
        message = "[Kore] demo.AbstractoViewModel debe ser una clase concreta",
        extra = """
            abstract class AbstractoViewModel(handle: SavedStateHandle) :
                KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun AbstractoScreen() {}
        """,
    )

    @Test
    fun givenPrivateModel_whenResolvingScreen_thenRequiresAccessibleClass() = errorEnPantalla(
        message = "[Kore] El ViewModel demo.OcultoViewModel debe ser accesible",
        extra = """
            private class OcultoViewModel(handle: SavedStateHandle) :
                KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun OcultoScreen() {}
        """,
    )

    @Test
    fun givenRequiredParameter_whenResolvingScreen_thenRequiresDefault() = errorEnPantalla(
        message = "necesita un valor por defecto",
        extra = "@KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen(b: String) {}",
    )

    @Test
    fun givenNonSerializableRoute_whenResolvingScreen_thenRequiresSerialization() = errorEnPantalla(
        message = "debe ser @Serializable",
        extra = """
        class SinSerializar
        @KoreScreen(SinSerializar::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen() {}
    """,
    )

    @Test
    fun givenPrivateRoute_whenResolvingScreen_thenRequiresAccessibleRoute() = errorEnPantalla(
        message = "debe ser accesible",
        extra = """
        @Serializable private object Oculta
        @KoreScreen(Oculta::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen() {}
    """,
    )

    @Test
    fun givenDirectAndIndirectDestinations_whenGeneratingSpec_thenPreservesScreenDescription() {
        val base =
            module(
                id = "base",
                source = source(
                    pkg = "base",
                    routeDescription = "Pantalla de base",
                    extra = """
            object Sesion : KoreGuardKey
            @KoreGuard(Sesion::class)
            class SesionGuard : Guard {
                override suspend fun check(route: Any): GuardResult = GuardResult.Allow
            }
            object Marco : KoreShellKey
            @KoreShell(Marco::class) @Composable fun marco(content: @Composable () -> Unit) { content() }
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun InicioScreen() {}
        """,
                ),
                extraSource = SourceFile.kotlin(
                    name = "Modelos.kt",
                    contents = """
            package puente
            import androidx.lifecycle.SavedStateHandle
            import base.Estado
            import base.Intent
            import com.keltam.kore.*

            @KoreModel class IndirectaViewModel(handle: SavedStateHandle) :
                KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })
            @KoreModel class VaciaViewModel(handle: SavedStateHandle) :
                KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })
        """,
                ),
            )
        val bridge =
            module(
                id = "puente",
                source = source(
                    pkg = "puente",
                    routeDescription = "Pantalla indirecta",
                    extra = """
            object Secundario : KoreGraph(listOf(base.Sesion), base.Marco)
            @InShell(base.Marco::class)
            @KoreScreen(Ruta::class, Secundario::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun IndirectaScreen() {}
            @Serializable object Vacia
            @KoreScreen(Vacia::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun VaciaScreen() {}
        """,
                ),
                classpath = listOf(element = base.outputDirectory),
            )
        val intermediary = compile(
            SourceFile.kotlin(
                name = "Intermedio.kt",
                contents = "package intermedio",
            ),
            classpath =
                listOf(element = bridge.outputDirectory) + listOf(KoreModuleHint::class.java, Module::class.java)
                    .map {
                        File(
                            it.protectionDomain.codeSource.location
                                .toURI(),
                        )
                    },
            inheritClassPath = false,
            options = mapOf(pair = "kore.moduleId" to "intermedio"),
        )
        assertEquals(
            expected = ExitCode.OK,
            actual = intermediary.exitCode,
            message = intermediary.messages,
        )
        val app =
            module(
                id = "app",
                source = source(
                    pkg = "app",
                    routeDescription = "Pantalla directa",
                    extra = """
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun InicioScreen() {}

            object Consulta {
                fun run(): String {
                    val names = koreDestinationRegistry.destinations.map { it.name }
                    return kotlinx.serialization.json.Json.encodeToString(names) + "\n" + koreSpec
                }
            }
        """,
                ),
                classpath = listOf(element = intermediary.outputDirectory),
                app = true,
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = app.exitCode,
            message = app.messages,
        )
        val urls = listOf(app, intermediary, bridge, base).map { it.outputDirectory.toURI().toURL() }
        val (names, spec) = URLClassLoader(urls.toTypedArray(), javaClass.classLoader).use { loader ->
            val query = loader.loadClass("app.Consulta")
            (query.getMethod("run").invoke(query.getField("INSTANCE").get(null)) as String).split(
                '\n',
                limit = 2,
            )
        }
        val modules = modules(json = spec)
        val screens = modules.flatMap { it.objects(key = "screens") }
        assertEquals(
            expected = listOf("app.Ruta", "base.Ruta", "puente.Ruta", "puente.Vacia"),
            actual = Json.parseToJsonElement(string = names).jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(
            expected = Json.parseToJsonElement(string = names).jsonArray.map { it.jsonPrimitive.content },
            actual = screens.map { it.getValue(key = "route").jsonObject.string(key = "name") },
        )
        val models = modules
            .flatMap { it.objects(key = "viewModels") }
            .associate { it.string(key = "name") to it.string(key = "description") }
        assertEquals(
            expected = "Pantalla indirecta",
            actual = models["puente.IndirectaViewModel"],
        )
        assertEquals(
            expected = "",
            actual = models["puente.VaciaViewModel"],
        )
        assertEquals(
            expected = "Pantalla directa",
            actual = models["app.InicioViewModel"],
        )
        val graph = modules
            .flatMap { it.objects(key = "graphs") }
            .single { it.string(key = "name") == "puente.Secundario" }
        assertEquals(
            expected = "base.Marco",
            actual = graph.string(key = "shell"),
        )
        assertEquals(
            expected = "base.Sesion",
            actual = graph
                .getValue(key = "guards")
                .jsonArray
                .single()
                .jsonPrimitive.content,
        )
    }

    @Test
    fun givenDuplicateRoutes_whenAggregating_thenRejectsRegistration() {
        val base = module(
            id = "base",
            source = source(
                pkg = "base",
                extra = "",
            ),
        )
        val first =
            module(
                id = "primero",
                source = source(
                    pkg = "primero",
                    extra = """
            @KoreScreen(base.Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen() {}
        """,
                ),
                classpath = listOf(element = base.outputDirectory),
            )
        val second =
            module(
                id = "segundo",
                source = source(
                    pkg = "segundo",
                    extra = """
            @KoreScreen(base.Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen() {}
        """,
                ),
                classpath = listOf(element = base.outputDirectory),
            )
        val app = module(
            id = "app",
            source = source(
                pkg = "app",
                extra = "",
            ),
            classpath = listOf(first.outputDirectory, second.outputDirectory, base.outputDirectory),
            app = true,
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = app.exitCode,
            message = app.messages,
        )
        assertContains(
            charSequence = app.messages,
            other = "La ruta base.Ruta se registra más de una vez: primero, segundo",
        )
    }

    @Test
    fun givenInvalidShellParameters_whenResolving_thenRejectsSignature() {
        errorEnPantalla(
            message = "@KoreShell requiere",
            extra = """
            object Marco : KoreShellKey
            @KoreShell(Marco::class) @Composable fun marco(content: () -> Unit) {}
        """,
        )
        errorEnPantalla(
            message = "@KoreShell requiere",
            extra = """
            object Marco : KoreShellKey
            @KoreShell(Marco::class) @Composable fun marco(content: @Composable () -> Unit, title: String) {}
        """,
        )
    }

    @Test
    fun givenFloatingDestination_whenUsingTransition_thenRejectsTransition() {
        listOf("Dialog", "BottomSheet").forEach { kind ->
            errorEnPantalla(
                message = "@WithTransition solo se admite en destinos de tipo Screen",
                extra = """
                @WithTransition(Fade::class)
                @KoreScreen(Ruta::class, kind = DestinationKind.$kind)
                @Composable fun InicioScreen() {}
            """,
            )
        }
    }

    @Test
    fun givenConflictingShellAnnotations_whenResolving_thenRejectsScreen() = errorEnPantalla(
        message = "@InShell y @NoShell",
        extra = """
        object Marco : KoreShellKey
        @InShell(Marco::class) @NoShell
        @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen() {}
    """,
    )

    @Test
    fun givenRoutesModuleWithoutHint_whenGeneratingSpec_thenQualifiesGraphShell() {
        val routes =
            compile(
                SourceFile.kotlin(
                    name = "Rutas.kt",
                    contents = """
            package rutas
            import com.keltam.kore.navigation.*
            object Marco : KoreShellKey
            object Grafo : KoreGraph(shell = Marco)
                    """.trimIndent(),
                ),
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = routes.exitCode,
            message = routes.messages,
        )
        val feature =
            module(
                id = "feature",
                source = source(
                    pkg = "feature",
                    extra = """
            @KoreScreen(Ruta::class, rutas.Grafo::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun InicioScreen() {}
        """,
                ),
                classpath = listOf(element = routes.outputDirectory),
            )
        val app =
            module(
                id = "app",
                source = source(
                    pkg = "app",
                    extra = """
            @KoreShell(rutas.Marco::class)
            @Composable fun marco(content: @Composable () -> Unit) { content() }

            object Consulta {
                fun run(): String {
                    check(koreDestinationRegistry.destinations.single().shell == rutas.Marco::class)
                    return koreSpec
                }
            }
        """,
                ),
                classpath = listOf(feature.outputDirectory, routes.outputDirectory),
                app = true,
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = app.exitCode,
            message = app.messages,
        )
        val modules = modules(json = app.run(className = "app.Consulta"))
        val fragment = modules.single { it.string(key = "id") == "feature" }
        val shell = modules
            .single { it.string(key = "id") == "app" }
            .objects(key = "shells")
            .single()
        assertEquals(
            expected = "rutas.Marco",
            actual = shell.string(key = "key"),
        )
        assertEquals(
            expected = "app.marco",
            actual = shell.string(key = "function"),
        )
        val graph = fragment.objects(key = "graphs").single()
        val screen = fragment.objects(key = "screens").single()
        assertEquals(
            expected = "rutas.Marco",
            actual = graph.string(key = "shell"),
        )
        assertFalse(actual = "shell" in screen)
    }

    @Test
    fun givenMissingShell_whenAggregating_thenRejectsKey() {
        val feature =
            module(
                id = "feature",
                source = source(
                    pkg = "feature",
                    extra = """
            object Marco : KoreShellKey
            @InShell(Marco::class)
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen() {}
        """,
                ),
            )
        val app = module(
            id = "app",
            source = source(
                pkg = "app",
                extra = "",
            ),
            classpath = listOf(element = feature.outputDirectory),
            app = true,
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = app.exitCode,
            message = app.messages,
        )
        assertContains(
            charSequence = app.messages,
            other = "Falta la implementación de la clave de navegación feature.Marco",
        )
    }

    @Test
    fun givenDuplicateShells_whenAggregating_thenRejectsBindings() {
        val routes = module(
            id = "rutas",
            source = source(
                pkg = "rutas",
                extra = "object Marco : KoreShellKey",
            ),
        )
        val classpath = listOf(element = routes.outputDirectory)
        val first =
            module(
                id = "primero",
                source = source(
                    pkg = "primero",
                    extra = """
            @KoreShell(rutas.Marco::class)
            @Composable fun marco(content: @Composable () -> Unit) { content() }
        """,
                ),
                classpath = classpath,
            )
        val second =
            module(
                id = "segundo",
                source = source(
                    pkg = "segundo",
                    extra = """
            @KoreShell(rutas.Marco::class)
            @Composable fun otro(content: @Composable () -> Unit) { content() }
        """,
                ),
                classpath = classpath,
            )
        val app =
            module(
                id = "app",
                source = source(
                    pkg = "app",
                    extra = "",
                ),
                classpath = listOf(first.outputDirectory, second.outputDirectory) + classpath,
                app = true,
            )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = app.exitCode,
            message = app.messages,
        )
        assertContains(
            charSequence = app.messages,
            other = "rutas.Marco tiene más de una implementación",
        )
    }

    @Test
    fun givenMissingGuard_whenAggregating_thenRejectsKey() {
        val feature =
            module(
                id = "feature",
                source = source(
                    pkg = "feature",
                    extra = """
            object Sesion : KoreGuardKey
            @Guarded(Sesion::class)
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen() {}
        """,
                ),
            )
        val app = module(
            id = "app",
            source = source(
                pkg = "app",
                extra = "",
            ),
            classpath = listOf(element = feature.outputDirectory),
            app = true,
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = app.exitCode,
            message = app.messages,
        )
        assertContains(
            charSequence = app.messages,
            other = "Falta la implementación de la clave de navegación feature.Sesion",
        )
    }

    @Test
    fun givenRepeatedGuard_whenResolving_thenRejectsDuplicate() = errorEnPantalla(
        message = "@Guarded repite la clave demo.Sesion",
        extra = """
        object Sesion : KoreGuardKey
        @Guarded(Sesion::class)
        @Guarded(Sesion::class)
        @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen() {}
    """,
    )

    @Test
    fun givenDuplicateGuards_whenAggregating_thenRejectsBindings() {
        val routes = module(
            id = "rutas",
            source = source(
                pkg = "rutas",
                extra = "object Sesion : KoreGuardKey",
            ),
        )
        val classpath = listOf(element = routes.outputDirectory)

        fun guard(id: String) = module(
            id = id,
            source = source(
                pkg = id,
                extra = """
            @KoreGuard(rutas.Sesion::class)
            class SesionGuard : Guard {
                override suspend fun check(route: Any): GuardResult = GuardResult.Allow
            }
        """,
            ),
            classpath = classpath,
        )
        val app = module(
            id = "app",
            source = source(
                pkg = "app",
                extra = "",
            ),
            classpath = classpath + listOf(
                guard(id = "primero").outputDirectory,
                guard(id = "segundo").outputDirectory,
            ),
            app = true,
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = app.exitCode,
            message = app.messages,
        )
        assertContains(
            charSequence = app.messages,
            other = "rutas.Sesion tiene más de una implementación",
        )
    }

    @Test
    fun givenInvalidGuard_whenResolving_thenRequiresGuardInterface() = errorEnPantalla(
        message = "@KoreGuard requiere una clase que implemente Guard",
        extra = """
        object Sesion : KoreGuardKey
        @KoreGuard(Sesion::class) class Invalido
    """,
    )

    @Test
    fun givenRepeatedGuards_whenGeneratingSpec_thenPreservesOrder() {
        val result =
            module(
                id = "pantallas",
                source = source(
                    pkg = "demo",
                    extra = """
            object Primero : KoreGuardKey
            object Segundo : KoreGuardKey
            object Tercero : KoreGuardKey
            object Grafo : KoreGraph(guards = listOf(Primero))

            @KoreGuard(Primero::class)
            class Implementacion : Guard {
                override suspend fun check(route: Any): GuardResult = GuardResult.Allow
            }

            @Guarded(Segundo::class)
            @Guarded(Primero::class)
            @Guarded(Tercero::class)
            @KoreScreen(route = Ruta::class, graph = Grafo::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun InicioScreen() {}

            object Probe {
                fun run(): String = com.keltam.kore.generated.KoreSpec_pantallas.json
            }
        """,
                ),
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        val spec = Json.parseToJsonElement(string = result.run(className = "demo.Probe")).jsonObject
        val fragment = spec
            .getValue(key = "modules")
            .jsonArray
            .single()
            .jsonObject
        val screen = fragment
            .getValue(key = "screens")
            .jsonArray
            .single()
            .jsonObject
        assertEquals(
            expected = listOf("demo.Primero", "demo.Segundo", "demo.Tercero"),
            actual = screen.getValue(key = "guards").jsonArray.map { it.jsonPrimitive.content },
        )
        val guard = fragment
            .getValue(key = "guards")
            .jsonArray
            .single()
            .jsonObject
        assertEquals(
            expected = "demo.Implementacion",
            actual = guard.getValue(key = "implementation").jsonPrimitive.content,
        )
    }

    @Test
    fun givenScreen_whenDeepLinkIsMissing_thenSuggestsRouteAndRequiredFields() = errorEnPantalla(
        message = "[Kore] Falta deepLink en @KoreScreen. Usa deepLink = \"mi-perfil/note-detail/{id}\"",
        extra = """
        @Serializable data class NoteDetailRoute(val id: Int, val title: String = "")
        @KoreScreen(NoteDetailRoute::class) @Composable fun InicioScreen() {}
        """,
        pkg = "demo.navigation.routes.mi_perfil",
    )

    @Test
    fun givenPattern_whenFieldDoesNotExist_thenReportsField() = errorEnPantalla(
        message = "[Kore] El campo 'otro' de deepLink no existe en la ruta",
        extra = """@KoreScreen(Ruta::class, deepLink = "demo/{otro}") @Composable fun InicioScreen() {}""",
    )

    @Test
    fun givenPattern_whenItIncludesAnAuthority_thenRejectsIt() = errorEnPantalla(
        message = "[Kore] Patrón deepLink inválido",
        extra = """@KoreScreen(Ruta::class, deepLink = "https://ejemplo.test/ruta") """ +
            """@Composable fun InicioScreen() {}""",
    )

    @Test
    fun givenRequiredField_whenItHasNoUsableName_thenReportsUncoveredField() = errorEnPantalla(
        message = "[Kore] El campo obligatorio de deepLink necesita un nombre serial válido como marcador",
        extra = """
        @Serializable data class DetalleRoute(@SerialName("") val id: Int)
        @KoreScreen(DetalleRoute::class, deepLink = "demo/detalle") @Composable fun InicioScreen() {}
        """,
    )

    @Test
    fun givenRequiredField_whenPatternOmitsIt_thenSuggestsIncludingItsSerialNameInThePath() = errorEnPantalla(
        message = """[Kore] Faltan campos obligatorios en el camino de deepLink: note-id. """ +
            """Usa deepLink = "demo/{section}/{note-id}"""",
        extra = """
        @Serializable data class DetalleRoute(
            val section: String,
            @SerialName("note-id") val id: Int,
            val title: String = "",
        )
        @KoreScreen(DetalleRoute::class, deepLink = "demo/{section}") @Composable fun InicioScreen() {}
        """,
    )

    @Test
    fun givenPatternWithRequiredFields_whenOptionalFieldIsOmitted_thenPublishesPattern() {
        val result =
            module(
                id = "pantallas",
                source = source(
                    pkg = "demo",
                    extra = """
            @Serializable data class DetalleRoute(val id: Int, val title: String = "")
            @KoreScreen(DetalleRoute::class, deepLink = "demo/detalle/{id}") @Composable fun InicioScreen() {}
            object Consulta {
                fun run(): String {
                    val destination = com.keltam.kore.generated.KoreDestinations_pantallas.destinations.single()
                    val registry = KoreDestinationRegistry(listOf(destination))
                    val json = kotlinx.serialization.json.Json { encodeDefaults = true }
                    val arguments = json.encodeToJsonElement(DetalleRoute.serializer(), DetalleRoute(42))
                        as kotlinx.serialization.json.JsonObject
                    val url = registry.urlFor(KoreObservedRoute(destination.serialName, arguments))
                    check(url == "/demo/detalle/42") { "URL inesperada: " + url }
                    return com.keltam.kore.generated.KoreSpec_pantallas.json
                }
            }
        """,
                ),
            )
        assertEquals(
            expected = ExitCode.OK,
            actual = result.exitCode,
            message = result.messages,
        )
        val module = modules(json = result.run(className = "demo.Consulta")).single()
        val screen = module.objects(key = "screens").single()
        assertEquals(
            expected = "demo/detalle/{id}",
            actual = screen.string(key = "deepLink"),
        )
    }

    private fun errorEnPantalla(
        message: String,
        extra: String,
        pkg: String = "demo",
    ) {
        val result = module(
            id = "pantallas",
            source = source(
                pkg = pkg,
                extra = extra,
            ),
        )
        assertEquals(
            expected = ExitCode.COMPILATION_ERROR,
            actual = result.exitCode,
            message = result.messages,
        )
        assertContains(
            charSequence = result.messages,
            other = message,
        )
    }

    private fun module(
        id: String,
        source: SourceFile,
        classpath: List<File> = emptyList(),
        app: Boolean = false,
        extraSource: SourceFile? = null,
    ): JvmCompilationResult = compile(
        *listOfNotNull(source, extraSource).toTypedArray(),
        options = mapOf("kore.moduleId" to id, "kore.app" to app.toString(), "kore.package" to id),
        classpath = classpath,
    ) {
        compilerPluginRegistrars = listOf(SerializationComponentRegistrar(), ComposePluginRegistrar())
    }.also { result ->
        if (result.exitCode != ExitCode.OK && id != "pantallas" && !app) {
            error(message = result.messages)
        }
    }

    private fun source(
        pkg: String,
        extra: String,
        routeDescription: String = "",
    ) = SourceFile.kotlin(
        name = "Pantalla.kt",
        contents = """
        package $pkg

        import androidx.compose.runtime.Composable
        import androidx.lifecycle.SavedStateHandle
        import com.keltam.kore.*
        import com.keltam.kore.navigation.*
        import kotlinx.serialization.SerialName
        import kotlinx.serialization.Serializable

        @Description("$routeDescription")
        @Serializable data class Ruta(@Min(1) val id: Int = 3)
        object Estado : UiState
        sealed interface Intent : UiIntent
        @KoreModel
        class InicioViewModel(handle: SavedStateHandle) : KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })
        @KoreModel
        class RespaldoViewModel(handle: SavedStateHandle) : KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })

        $extra
        """.trimIndent(),
    )
}
