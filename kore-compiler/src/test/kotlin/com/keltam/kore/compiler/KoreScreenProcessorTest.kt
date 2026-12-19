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
                "pantallas",
                source(
                    "demo",
                    """
            object Marco : KoreShellKey
            context(label: String)
            @KoreShell(Marco::class) @Composable fun marco(content: @Composable () -> Unit) { content() }
            context(label: String)
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen() {}
        """,
                ),
            )
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        assertContains(result.messages, "[Kore] @KoreScreen no admite parámetros de contexto")
        assertContains(result.messages, "[Kore] @KoreShell no admite parámetros de contexto")
    }

    @Test
    fun givenScreens_whenCompiledWithDriver_thenRegistersDriverAndEncoderAndKeepsExclusions() {
        val fixture =
            source(
                "demo",
                """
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
        val with = compileFixture(listOf(File(System.getProperty("kore.driver.fixture"))))
        val warning = "[Kore] El UiState de la pantalla no es @Serializable: el driver solo publica su forma."
        assertEquals(ExitCode.OK, without.exitCode, without.messages)
        assertEquals(ExitCode.OK, with.exitCode, with.messages)
        assertFalse(without.messages.contains(warning))
        assertEquals(1, with.messages.lineSequence().count { warning in it }, with.messages)
        val baseline = without.generatedFilesByName()
        val changed = with.generatedFilesByName().filter { (name, code) -> baseline[name] != code }
        val module = "KoreModule_driverfixture.kt"
        assertEquals(setOf(module, "KoreModules.kt"), changed.keys)
        assertFalse("KoreNavigation" in baseline.getValue(module))
        assertContains(changed.getValue(module), "single { KoreNavigation() }")
        assertFalse(baseline.values.any { "KoreDriver" in it || "bindDriverState" in it })
        assertContains(
            changed.getValue(module),
            "val stateJson = Json { encodeDefaults = true }; it.bindDriverState { state -> stateJson.encodeToString(state) }",
        )
        assertContains(
            changed.getValue(module),
            "single { KoreDriver(get(), koreSpec, getOrNull<KoreDriverPolicy>()) }",
        )
        assertContains(changed.getValue("KoreModules.kt"), "KoreModule_driverfixture.module")
        val spec = with.generatedFilesByName().getValue("KoreSpec_driverfixture.kt")
        assertEquals(2, Regex("""driver[^a-zA-Z]+false""").findAll(spec).count())
    }

    @Test
    fun givenExternalViewModelWithoutDriver_whenCompilingScreen_thenWarnsAboutStatePublishing() {
        val models =
            module(
                "models",
                source(
                    "models",
                    """
            @Serializable data class EstadoExterno(val count: Int = 0) : UiState
            sealed interface IntentExterno : UiIntent
            @KoreModel class ExternoViewModel(handle: SavedStateHandle) :
                KoreViewModel<EstadoExterno, IntentExterno, UiEffect>(handle, { EstadoExterno() })
        """,
                ),
            )
        val screens =
            module(
                "screens",
                SourceFile.kotlin(
                    "Externo.kt",
                    """
            package models
            import androidx.compose.runtime.Composable
            import com.keltam.kore.KoreScreen
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun ExternoScreen() {}
        """,
                ),
                classpath = listOf(models.outputDirectory, File(System.getProperty("kore.driver.fixture"))),
            )

        assertEquals(ExitCode.OK, screens.exitCode, screens.messages)
        assertContains(screens.messages, "Ese módulo necesita kore-driver para publicar el estado.")
    }

    @Test
    fun givenRemovedModelDescription_whenCompiled_thenKotlinRejectsTheArgument() {
        val result =
            module(
                "pantallas",
                source(
                    "demo",
                    """
            @KoreModel(description = "Anterior")
            class ModeloAntiguo(handle: SavedStateHandle) :
                KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })
        """,
                ),
            )
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        assertContains(result.messages, "'description'")
    }

    @Test
    fun givenDefaultAndExplicitGraphs_whenGeneratingSpec_thenUsesRouteDescription() {
        val result =
            module(
                "pantallas",
                source(
                    "demo",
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
                    val error = registry.resolveRoute("demo.Ruta", "{\"id\":0}") as KoreNavigationResult.InvalidArguments
                    check(error.violations.single().field == "/id")
                    return com.keltam.kore.generated.KoreSpec_pantallas.json
                }
            }
        """,
                ),
            )
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        val spec = Json
            .parseToJsonElement(result.run("demo.Consulta"))
            .jsonObject
            .getValue("modules")
            .jsonArray
            .single()
            .jsonObject
        val screens = spec.getValue("screens").jsonArray.map { it.jsonObject }
        val dialog = screens.single { it.getValue("kind").jsonPrimitive.content == "Dialog" }
        val sheet = screens.single { it.getValue("kind").jsonPrimitive.content == "BottomSheet" }
        assertFalse("deepLink" in sheet)
        val normal = screens.single { it.getValue("graph").jsonPrimitive.content == "com.keltam.kore.navigation.Main" }
        assertEquals("demo.InicioViewModel", normal.string("viewModel"))
        assertEquals("Descripción de la pantalla", normal.string("description"))
        assertEquals(normal["description"], normal.getValue("inputSchema").jsonObject["description"])
        assertEquals("demo.DialogoViewModel", dialog.string("viewModel"))
        assertEquals("demo.HojaViewModel", sheet.string("viewModel"))
        assertEquals("", dialog.string("description"))
        assertEquals("demo.Secundario", dialog.getValue("graph").jsonPrimitive.content)
        assertEquals(
            "otra",
            dialog
                .getValue("route")
                .jsonObject
                .getValue("type")
                .jsonPrimitive.content,
        )
        assertEquals("com.keltam.kore.navigation.Main", normal.getValue("graph").jsonPrimitive.content)
        val models = spec
            .getValue("viewModels")
            .jsonArray
            .map { it.jsonObject }
            .associate { it.getValue("name").jsonPrimitive.content to it.getValue("description").jsonPrimitive.content }
        assertEquals("Descripción de la pantalla", models["demo.InicioViewModel"])
        assertEquals("", models["demo.RespaldoViewModel"])
        val graphs = spec
            .getValue("graphs")
            .jsonArray
            .map { it.jsonObject }
            .associateBy { it.getValue("name").jsonPrimitive.content }
        val graph = graphs.getValue("demo.Secundario")
        assertEquals("demo.Marco", graph.getValue("shell").jsonPrimitive.content)
        assertEquals("demo.Panel", graph.getValue("host").jsonPrimitive.content)
        assertEquals("com.keltam.kore.navigation.MainHost", graph.getValue("compactHost").jsonPrimitive.content)
        assertEquals("com.keltam.kore.navigation.Fade", graph.getValue("transition").jsonPrimitive.content)
        assertEquals("demo/ruta/{id}", normal.getValue("deepLink").jsonPrimitive.content)
        assertFalse("deepLink" in dialog)
        assertFalse("shell" in dialog)
        assertFalse("transition" in dialog)
        val redundant = screens.single {
            it
                .getValue("route")
                .jsonObject
                .getValue("name")
                .jsonPrimitive.content ==
                "demo.Redundante"
        }
        assertFalse("deepLink" in redundant)
        assertFalse("shell" in redundant)
        assertFalse("transition" in redundant)
        val noShell = screens.single { it.getValue("graph").jsonPrimitive.content == "demo.Tercero" }
        assertEquals(JsonNull, noShell["shell"])
        assertEquals("demo.Giro", noShell.getValue("transition").jsonPrimitive.content)
        assertEquals(
            listOf("demo.Sesion", "demo.Otro.Sesion"),
            graph.getValue("guards").jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(
            "demo.Otro.Marco",
            graphs
                .getValue("demo.Tercero")
                .getValue("shell")
                .jsonPrimitive.content,
        )
        val shells = spec.getValue("shells").jsonArray.map { it.jsonObject }.associate {
            it.getValue("key").jsonPrimitive.content to it.getValue("function").jsonPrimitive.content
        }
        assertEquals(mapOf("demo.Marco" to "demo.marco", "demo.Otro.Marco" to "demo.otroMarco"), shells)
        val destinations = result.generatedFilesByName().getValue("KoreDestinations_pantallas.kt")
        assertContains(destinations, "koreDestination<Ruta, InicioViewModel>")
        assertContains(destinations, "InicioScreen()")
    }

    @Test
    fun givenMissingNavigation_whenCompiling_thenPublishesSpecAndWarns() {
        val result = compile(
            SourceFile.kotlin(
                "Pantalla.kt",
                """
                package simple
                import androidx.compose.runtime.Composable
                import androidx.lifecycle.SavedStateHandle
                import com.keltam.kore.*
                import kotlinx.serialization.Serializable

                @Serializable object Ruta
                object Estado : UiState
                sealed interface Intent : UiIntent
                @KoreModel
                class InicioViewModel(handle: SavedStateHandle) : KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })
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
            options = mapOf("kore.moduleId" to "simple"),
        ) {
            compilerPluginRegistrars = listOf(SerializationComponentRegistrar(), ComposePluginRegistrar())
        }
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        assertContains(result.messages, "Falta kore-navigation")
        assertContains(result.generatedFilesByName().getValue("KoreSpec_simple.kt"), "simple.Ruta")
        assertFalse("KoreDestinations_simple.kt" in result.generatedFilesByName())
    }

    @Test
    fun givenOverloadedScreen_whenResolvingScreen_thenRejectsAmbiguousCall() = errorEnPantalla(
        "[Kore] @KoreScreen tiene sobrecargas",
        """
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun InicioScreen(title: String = "") {}
            @Composable fun InicioScreen() {}
        """,
    )

    @Test
    fun givenMissingSuffix_whenResolvingScreen_thenRequiresScreenName() = errorEnPantalla(
        "[Kore] @KoreScreen requiere un nombre con el formato <X>Screen",
        """
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun Inicio() {}
        """,
    )

    @Test
    fun givenEmptyBase_whenResolvingScreen_thenRequiresNonEmptyBase() = errorEnPantalla(
        "con una base no vacía",
        """
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun Screen() {}
        """,
    )

    @Test
    fun givenMissingModel_whenResolvingScreen_thenNamesExpectedClass() = errorEnPantalla(
        "[Kore] No se encontró demo.AusenteViewModel",
        """
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun AusenteScreen() {}
        """,
    )

    @Test
    fun givenModelParameter_whenResolvingScreen_thenExplainsNameLookup() = errorEnPantalla(
        "[Kore] @KoreScreen no admite parámetros KoreViewModel. El ViewModel se resuelve por nombre",
        """
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun InicioScreen(model: InicioViewModel) {}
        """,
    )

    @Test
    fun givenTwoModelParameters_whenResolvingScreen_thenRejectsBoth() = errorEnPantalla(
        "[Kore] @KoreScreen no admite parámetros KoreViewModel",
        """
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun InicioScreen(a: InicioViewModel, b: InicioViewModel) {}
        """,
    )

    @Test
    fun givenOptionalNullableModel_whenResolvingScreen_thenRejectsParameter() = errorEnPantalla(
        "El ViewModel se resuelve por nombre",
        """
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun InicioScreen(model: InicioViewModel? = null) {}
        """,
    )

    @Test
    fun givenUnannotatedModel_whenResolvingScreen_thenRequiresKoreModel() = errorEnPantalla(
        "[Kore] Falta @KoreModel en demo.SinRegistroViewModel",
        """
            class SinRegistroViewModel(handle: SavedStateHandle) : KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun SinRegistroScreen() {}
        """,
    )

    @Test
    fun givenAbstractModel_whenResolvingScreen_thenRequiresConcreteClass() = errorEnPantalla(
        "[Kore] demo.AbstractoViewModel debe ser una clase concreta",
        """
            abstract class AbstractoViewModel(handle: SavedStateHandle) :
                KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun AbstractoScreen() {}
        """,
    )

    @Test
    fun givenPrivateModel_whenResolvingScreen_thenRequiresAccessibleClass() = errorEnPantalla(
        "[Kore] El ViewModel demo.OcultoViewModel debe ser accesible",
        """
            private class OcultoViewModel(handle: SavedStateHandle) :
                KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun OcultoScreen() {}
        """,
    )

    @Test
    fun givenRequiredParameter_whenResolvingScreen_thenRequiresDefault() = errorEnPantalla(
        "necesita un valor por defecto",
        "@KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen(b: String) {}",
    )

    @Test
    fun givenNonSerializableRoute_whenResolvingScreen_thenRequiresSerialization() = errorEnPantalla(
        "debe ser @Serializable",
        """
        class SinSerializar
        @KoreScreen(SinSerializar::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen() {}
    """,
    )

    @Test
    fun givenPrivateRoute_whenResolvingScreen_thenRequiresAccessibleRoute() = errorEnPantalla(
        "debe ser accesible",
        """
        @Serializable private object Oculta
        @KoreScreen(Oculta::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen() {}
    """,
    )

    @Test
    fun givenDirectAndIndirectDestinations_whenGeneratingSpec_thenPreservesScreenDescription() {
        val base =
            module(
                "base",
                source(
                    "base",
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
                    "Modelos.kt",
                    """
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
                "puente",
                source(
                    "puente",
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
                classpath = listOf(base.outputDirectory),
            )
        val intermediary = compile(
            SourceFile.kotlin("Intermedio.kt", "package intermedio"),
            classpath = listOf(bridge.outputDirectory) + listOf(KoreModuleHint::class.java, Module::class.java)
                .map {
                    File(
                        it.protectionDomain.codeSource.location
                            .toURI(),
                    )
                },
            inheritClassPath = false,
            options = mapOf("kore.moduleId" to "intermedio"),
        )
        assertEquals(ExitCode.OK, intermediary.exitCode, intermediary.messages)
        val app =
            module(
                "app",
                source(
                    "app",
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
                listOf(intermediary.outputDirectory),
                app = true,
            )
        assertEquals(ExitCode.OK, app.exitCode, app.messages)
        val urls = listOf(app, intermediary, bridge, base).map { it.outputDirectory.toURI().toURL() }
        val (names, spec) = URLClassLoader(urls.toTypedArray(), javaClass.classLoader).use { loader ->
            val query = loader.loadClass("app.Consulta")
            (query.getMethod("run").invoke(query.getField("INSTANCE").get(null)) as String).split(
                '\n',
                limit = 2,
            )
        }
        val modules = modules(spec)
        val screens = modules.flatMap { it.objects("screens") }
        assertEquals(
            listOf("app.Ruta", "base.Ruta", "puente.Ruta", "puente.Vacia"),
            Json.parseToJsonElement(names).jsonArray.map { it.jsonPrimitive.content },
        )
        assertEquals(
            Json.parseToJsonElement(names).jsonArray.map { it.jsonPrimitive.content },
            screens.map { it.getValue("route").jsonObject.string("name") },
        )
        val models = modules
            .flatMap { it.objects("viewModels") }
            .associate { it.string("name") to it.string("description") }
        assertEquals("Pantalla indirecta", models["puente.IndirectaViewModel"])
        assertEquals("", models["puente.VaciaViewModel"])
        assertEquals("Pantalla directa", models["app.InicioViewModel"])
        val graph = modules
            .flatMap { it.objects("graphs") }
            .single { it.string("name") == "puente.Secundario" }
        assertEquals("base.Marco", graph.string("shell"))
        assertEquals(
            "base.Sesion",
            graph
                .getValue("guards")
                .jsonArray
                .single()
                .jsonPrimitive.content,
        )
    }

    @Test
    fun givenDuplicateRoutes_whenAggregating_thenRejectsRegistration() {
        val base = module("base", source("base", ""))
        val first =
            module(
                "primero",
                source(
                    "primero",
                    """
            @KoreScreen(base.Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen() {}
        """,
                ),
                classpath = listOf(base.outputDirectory),
            )
        val second =
            module(
                "segundo",
                source(
                    "segundo",
                    """
            @KoreScreen(base.Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen() {}
        """,
                ),
                classpath = listOf(base.outputDirectory),
            )
        val app = module(
            "app",
            source("app", ""),
            listOf(first.outputDirectory, second.outputDirectory, base.outputDirectory),
            app = true,
        )
        assertEquals(ExitCode.COMPILATION_ERROR, app.exitCode, app.messages)
        assertContains(app.messages, "La ruta base.Ruta se registra más de una vez: primero, segundo")
    }

    @Test
    fun givenInvalidShellParameters_whenResolving_thenRejectsSignature() {
        errorEnPantalla(
            "@KoreShell requiere",
            """
            object Marco : KoreShellKey
            @KoreShell(Marco::class) @Composable fun marco(content: () -> Unit) {}
        """,
        )
        errorEnPantalla(
            "@KoreShell requiere",
            """
            object Marco : KoreShellKey
            @KoreShell(Marco::class) @Composable fun marco(content: @Composable () -> Unit, title: String) {}
        """,
        )
    }

    @Test
    fun givenFloatingDestination_whenUsingTransition_thenRejectsTransition() {
        listOf("Dialog", "BottomSheet").forEach { kind ->
            errorEnPantalla(
                "@WithTransition solo se admite en destinos de tipo Screen",
                """
                @WithTransition(Fade::class)
                @KoreScreen(Ruta::class, kind = DestinationKind.$kind)
                @Composable fun InicioScreen() {}
            """,
            )
        }
    }

    @Test
    fun givenConflictingShellAnnotations_whenResolving_thenRejectsScreen() = errorEnPantalla(
        "@InShell y @NoShell",
        """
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
                    "Rutas.kt",
                    """
            package rutas
            import com.keltam.kore.navigation.*
            object Marco : KoreShellKey
            object Grafo : KoreGraph(shell = Marco)
                    """.trimIndent(),
                ),
            )
        assertEquals(ExitCode.OK, routes.exitCode, routes.messages)
        val feature =
            module(
                "feature",
                source(
                    "feature",
                    """
            @KoreScreen(Ruta::class, rutas.Grafo::class, deepLink = KoreScreen.NO_LINK)
            @Composable fun InicioScreen() {}
        """,
                ),
                listOf(routes.outputDirectory),
            )
        val app =
            module(
                "app",
                source(
                    "app",
                    """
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
                listOf(feature.outputDirectory, routes.outputDirectory),
                app = true,
            )
        assertEquals(ExitCode.OK, app.exitCode, app.messages)
        val modules = modules(app.run("app.Consulta"))
        val fragment = modules.single { it.string("id") == "feature" }
        val shell = modules
            .single { it.string("id") == "app" }
            .objects("shells")
            .single()
        assertEquals("rutas.Marco", shell.string("key"))
        assertEquals("app.marco", shell.string("function"))
        val graph = fragment.objects("graphs").single()
        val screen = fragment.objects("screens").single()
        assertEquals("rutas.Marco", graph.string("shell"))
        assertFalse("shell" in screen)
    }

    @Test
    fun givenMissingShell_whenAggregating_thenRejectsKey() {
        val feature =
            module(
                "feature",
                source(
                    "feature",
                    """
            object Marco : KoreShellKey
            @InShell(Marco::class)
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen() {}
        """,
                ),
            )
        val app = module(
            "app",
            source("app", ""),
            listOf(feature.outputDirectory),
            app = true,
        )
        assertEquals(ExitCode.COMPILATION_ERROR, app.exitCode, app.messages)
        assertContains(app.messages, "Falta la implementación de la clave de navegación feature.Marco")
    }

    @Test
    fun givenDuplicateShells_whenAggregating_thenRejectsBindings() {
        val routes = module("rutas", source("rutas", "object Marco : KoreShellKey"))
        val classpath = listOf(routes.outputDirectory)
        val first =
            module(
                "primero",
                source(
                    "primero",
                    """
            @KoreShell(rutas.Marco::class)
            @Composable fun marco(content: @Composable () -> Unit) { content() }
        """,
                ),
                classpath,
            )
        val second =
            module(
                "segundo",
                source(
                    "segundo",
                    """
            @KoreShell(rutas.Marco::class)
            @Composable fun otro(content: @Composable () -> Unit) { content() }
        """,
                ),
                classpath,
            )
        val app =
            module(
                "app",
                source("app", ""),
                listOf(first.outputDirectory, second.outputDirectory) + classpath,
                app = true,
            )
        assertEquals(ExitCode.COMPILATION_ERROR, app.exitCode, app.messages)
        assertContains(app.messages, "rutas.Marco tiene más de una implementación")
    }

    @Test
    fun givenMissingGuard_whenAggregating_thenRejectsKey() {
        val feature =
            module(
                "feature",
                source(
                    "feature",
                    """
            object Sesion : KoreGuardKey
            @Guarded(Sesion::class)
            @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen() {}
        """,
                ),
            )
        val app = module(
            "app",
            source("app", ""),
            listOf(feature.outputDirectory),
            app = true,
        )
        assertEquals(ExitCode.COMPILATION_ERROR, app.exitCode, app.messages)
        assertContains(app.messages, "Falta la implementación de la clave de navegación feature.Sesion")
    }

    @Test
    fun givenRepeatedGuard_whenResolving_thenRejectsDuplicate() = errorEnPantalla(
        "@Guarded repite la clave demo.Sesion",
        """
        object Sesion : KoreGuardKey
        @Guarded(Sesion::class)
        @Guarded(Sesion::class)
        @KoreScreen(Ruta::class, deepLink = KoreScreen.NO_LINK) @Composable fun InicioScreen() {}
    """,
    )

    @Test
    fun givenDuplicateGuards_whenAggregating_thenRejectsBindings() {
        val routes = module("rutas", source("rutas", "object Sesion : KoreGuardKey"))
        val classpath = listOf(routes.outputDirectory)

        fun guard(id: String) = module(
            id,
            source(
                id,
                """
            @KoreGuard(rutas.Sesion::class)
            class SesionGuard : Guard {
                override suspend fun check(route: Any): GuardResult = GuardResult.Allow
            }
        """,
            ),
            classpath,
        )
        val app = module(
            "app",
            source("app", ""),
            classpath + listOf(
                guard("primero").outputDirectory,
                guard("segundo").outputDirectory,
            ),
            app = true,
        )
        assertEquals(ExitCode.COMPILATION_ERROR, app.exitCode, app.messages)
        assertContains(app.messages, "rutas.Sesion tiene más de una implementación")
    }

    @Test
    fun givenInvalidGuard_whenResolving_thenRequiresGuardInterface() = errorEnPantalla(
        "@KoreGuard requiere una clase que implemente Guard",
        """
        object Sesion : KoreGuardKey
        @KoreGuard(Sesion::class) class Invalido
    """,
    )

    @Test
    fun givenRepeatedGuards_whenGeneratingSpec_thenPreservesOrder() {
        val result =
            module(
                "pantallas",
                source(
                    "demo",
                    """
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
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        val spec = Json.parseToJsonElement(result.run("demo.Probe")).jsonObject
        val fragment = spec
            .getValue("modules")
            .jsonArray
            .single()
            .jsonObject
        val screen = fragment
            .getValue("screens")
            .jsonArray
            .single()
            .jsonObject
        assertEquals(
            listOf("demo.Primero", "demo.Segundo", "demo.Tercero"),
            screen.getValue("guards").jsonArray.map { it.jsonPrimitive.content },
        )
        val guard = fragment
            .getValue("guards")
            .jsonArray
            .single()
            .jsonObject
        assertEquals("demo.Implementacion", guard.getValue("implementation").jsonPrimitive.content)
    }

    @Test
    fun givenScreen_whenDeepLinkIsMissing_thenSuggestsRouteAndRequiredFields() = errorEnPantalla(
        "[Kore] Falta deepLink en @KoreScreen. Usa deepLink = \"mi-perfil/note-detail/{id}\"",
        """
        @Serializable data class NoteDetailRoute(val id: Int, val title: String = "")
        @KoreScreen(NoteDetailRoute::class) @Composable fun InicioScreen() {}
        """,
        pkg = "demo.navigation.routes.mi_perfil",
    )

    @Test
    fun givenPattern_whenFieldDoesNotExist_thenReportsField() = errorEnPantalla(
        "[Kore] El campo 'otro' de deepLink no existe en la ruta",
        """@KoreScreen(Ruta::class, deepLink = "demo/{otro}") @Composable fun InicioScreen() {}""",
    )

    @Test
    fun givenPattern_whenItIncludesAnAuthority_thenRejectsIt() = errorEnPantalla(
        "[Kore] Patrón deepLink inválido",
        """@KoreScreen(Ruta::class, deepLink = "https://ejemplo.test/ruta") @Composable fun InicioScreen() {}""",
    )

    @Test
    fun givenRequiredField_whenItHasNoUsableName_thenReportsUncoveredField() = errorEnPantalla(
        "[Kore] El campo obligatorio de deepLink necesita un nombre serial válido como marcador",
        """
        @Serializable data class DetalleRoute(@SerialName("") val id: Int)
        @KoreScreen(DetalleRoute::class, deepLink = "demo/detalle") @Composable fun InicioScreen() {}
        """,
    )

    @Test
    fun givenRequiredField_whenPatternOmitsIt_thenSuggestsIncludingItsSerialNameInThePath() = errorEnPantalla(
        """[Kore] Faltan campos obligatorios en el camino de deepLink: note-id. Usa deepLink = "demo/{section}/{note-id}"""",
        """
        @Serializable data class DetalleRoute(val section: String, @SerialName("note-id") val id: Int, val title: String = "")
        @KoreScreen(DetalleRoute::class, deepLink = "demo/{section}") @Composable fun InicioScreen() {}
        """,
    )

    @Test
    fun givenPatternWithRequiredFields_whenOptionalFieldIsOmitted_thenPublishesPattern() {
        val result =
            module(
                "pantallas",
                source(
                    "demo",
                    """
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
        assertEquals(ExitCode.OK, result.exitCode, result.messages)
        val module = modules(result.run("demo.Consulta")).single()
        val screen = module.objects("screens").single()
        assertEquals("demo/detalle/{id}", screen.string("deepLink"))
    }

    private fun errorEnPantalla(
        message: String,
        extra: String,
        pkg: String = "demo",
    ) {
        val result = module("pantallas", source(pkg, extra))
        assertEquals(ExitCode.COMPILATION_ERROR, result.exitCode, result.messages)
        assertContains(result.messages, message)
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
            error(result.messages)
        }
    }

    private fun source(
        pkg: String,
        extra: String,
        routeDescription: String = "",
    ) = SourceFile.kotlin(
        "Pantalla.kt",
        """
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
