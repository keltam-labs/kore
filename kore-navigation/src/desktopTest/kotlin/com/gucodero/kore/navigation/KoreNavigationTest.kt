package com.gucodero.kore.navigation

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.DialogNavigator
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.gucodero.kore.DestinationKind
import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.UiEffect
import com.gucodero.kore.UiIntent
import com.gucodero.kore.UiState
import com.gucodero.kore.compose.OnNavigation
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class KoreNavigationTest {
    @AfterTest
    fun cerrarKoin() {
        stopKoin()
    }

    @Test
    fun `el host reúne destinos y el ViewModel lee argumentos y valores predeterminados`() = runComposeUiTest {
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle { nav.apply(abrir(Ficha(7))) }
        onNodeWithText("7: Nueva").assertIsDisplayed()
        runOnIdle { nav.apply(abrir(Ficha(11, "Guardada"))) }
        onNodeWithText("11: Guardada").assertIsDisplayed()
        runOnIdle { nav.apply(NavCommand.Back("Modelo", "cerrar", Unit)) }
        onNodeWithText("7: Nueva").assertIsDisplayed()
    }

    @Test
    fun `singleTop reemplaza el ViewModel con argumentos nuevos y conserva la pila`() = runComposeUiTest {
        lateinit var model: Modelo
        iniciarKoin(registro(onFicha = { model = it }))
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        runOnIdle { nav.apply(abrir(Ficha(0))) }
        onNodeWithText("0: Nueva").assertIsDisplayed()
        runOnIdle { nav.apply(abrir(Ficha(1))) }
        onNodeWithText("1: Nueva").assertIsDisplayed()
        val anterior = runOnIdle { model }
        val entradaAnterior = runOnIdle { nav.previousBackStackEntry }
        runOnIdle { nav.apply(abrir(Ficha(1), NavOptions(singleTop = true))) }
        runOnIdle { assertSame(anterior, model) }
        runOnIdle { nav.apply(abrir(Ficha(2), NavOptions(singleTop = true))) }
        onNodeWithText("2: Nueva").assertIsDisplayed()
        runOnIdle {
            assertNotSame(anterior, model)
            assertSame(entradaAnterior, nav.previousBackStackEntry)
            nav.apply(NavCommand.Back("Modelo", "cerrar", null))
        }
        onNodeWithText("0: Nueva").assertIsDisplayed()
    }

    @Test
    fun `el destino generado consume órdenes del ViewModel`() = runComposeUiTest {
        lateinit var model: Modelo
        iniciarKoin(registro(onFicha = { model = it }))
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        runOnIdle { nav.apply(abrir(Ficha(1))) }
        onNodeWithText("1: Nueva").assertIsDisplayed()
        runOnIdle { model.abrirAviso() }
        onNodeWithText("Aviso").assertIsDisplayed()
    }

    @Test
    fun `rechaza OnNavigation del usuario dentro del destino generado`() {
        iniciarKoin(registro(onFicha = { it.OnNavigation {} }))
        val error = assertFailsWith<IllegalStateException> {
            runComposeUiTest {
                setContent { KoreNavHost(Ficha(1)) }
                waitForIdle()
            }
        }
        assertEquals("KoreNavHost ya aplica la navegación de este ViewModel", error.message)
    }

    @Test
    fun `OnNavigation permite consumir órdenes fuera del host`() = runComposeUiTest {
        val model = Modelo(SavedStateHandle())
        val commands = mutableListOf<NavCommand>()
        setContent { model.OnNavigation { commands.add(it) } }
        runOnIdle { model.abrirAviso() }
        runOnIdle { assertEquals(abrir(Aviso), commands.single()) }
    }

    @Test
    fun `back conserva la entrada inicial`() = runComposeUiTest {
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        runOnIdle { nav.apply(NavCommand.Back("Modelo", "cerrar", null)) }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle { assertNull(nav.previousBackStackEntry) }
    }

    @Test
    fun `la hoja se cierra al tocar afuera y permanece al tocar adentro`() = runComposeUiTest {
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        runOnIdle { nav.apply(abrir(Hoja)) }
        val hoja = onNodeWithText("Hoja")
        runOnUiThread { hoja.performTouchInput { click() } }
        hoja.assertIsDisplayed()
        runOnUiThread { hoja.performTouchInput { click(Offset(center.x, -20f)) } }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle { assertTrue(nav.currentDestination?.hasRoute<Inicio>() == true) }
    }

    @Test
    fun `un host propio combina destinos manuales y registrados y abre un diálogo`() = runComposeUiTest {
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            NavHost(nav, Inicio) {
                koreDestinations(Main, nav)
                composable<Manual> { BasicText("Manual") }
            }
        }
        runOnIdle { nav.apply(abrir(Manual)) }
        onNodeWithText("Manual").assertIsDisplayed()
        runOnIdle { nav.apply(abrir(Aviso)) }
        onNodeWithText("Aviso").assertIsDisplayed()
        runOnIdle { assertIs<DialogNavigator.Destination>(nav.currentDestination) }
        runOnIdle { nav.apply(NavCommand.Back("Modelo", "cerrar", null)) }
        onNodeWithText("Manual").assertIsDisplayed()
        runOnIdle { nav.apply(abrir(Hoja)) }
        onNodeWithText("Hoja").assertIsDisplayed()
        runOnIdle { assertIs<DialogNavigator.Destination>(nav.currentDestination) }
    }

    @Test
    fun `las órdenes aplican singleTop popUpTo atrás backTo y reemplazo de pila`() = runComposeUiTest {
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        runOnIdle {
            nav.apply(abrir(Ficha(1)))
            nav.apply(abrir(Ficha(2), NavOptions(singleTop = true)))
            assertEquals(Ficha(2), nav.currentBackStackEntry?.toRoute<Ficha>())
            assertTrue(nav.previousBackStackEntry?.destination?.hasRoute<Inicio>() == true)

            nav.apply(abrir(Seccion))
            nav.apply(abrir(Ficha(3), NavOptions(popUpTo = NavOptions.PopUpTo(Ficha::class, true))))
            assertTrue(nav.previousBackStackEntry?.destination?.hasRoute<Inicio>() == true)
            nav.apply(NavCommand.BackTo("Modelo", "volver", Inicio::class, inclusive = false))
            assertTrue(nav.currentDestination?.hasRoute<Inicio>() == true)

            nav.apply(abrir(Seccion))
            nav.apply(abrir(Ficha(4)))
            nav.apply(NavCommand.BackTo("Modelo", "volver", Seccion::class, inclusive = true))
            assertTrue(nav.currentDestination?.hasRoute<Inicio>() == true)
            nav.apply(abrir(Seccion))
            nav.apply(NavCommand.ReplaceAll("Modelo", "reemplazar", Ficha(5)))
            assertEquals(Ficha(5), nav.currentBackStackEntry?.toRoute<Ficha>())
            assertNull(nav.previousBackStackEntry)
        }
    }

    @Test
    fun `restoreStack guarda la pila de una sección y restaura sus argumentos`() = runComposeUiTest {
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        runOnIdle {
            nav.apply(abrir(Seccion))
            nav.apply(abrir(Ficha(9)))
            nav.apply(abrir(Inicio, NavOptions(restoreStack = true)))
            assertTrue(nav.currentDestination?.hasRoute<Inicio>() == true)
            assertNull(nav.previousBackStackEntry)
            nav.apply(abrir(Seccion, NavOptions(restoreStack = true)))
            assertEquals(Ficha(9), nav.currentBackStackEntry?.toRoute<Ficha>())
            assertTrue(nav.previousBackStackEntry?.destination?.hasRoute<Seccion>() == true)
        }
    }

    @Test
    fun `resuelve rutas seriales y distingue tipos desconocidos de JSON inválido`() {
        val registry = registro()
        assertEquals(KoreNavigationResult.Navigated(Ficha(7)), registry.resolveRoute("ficha", """{"id":7}"""))
        assertEquals(KoreNavigationResult.UnknownRoute, registry.resolveRoute("desconocida", "{"))
        val error = assertIs<KoreNavigationResult.InvalidArguments>(registry.resolveRoute("ficha", "{"))
        assertEquals("", error.violations.single().field)
    }

    @Test
    fun `un check del constructor se reporta como argumentos inválidos`() {
        val result = registro().resolveRoute("ficha", """{"id":-1}""")
        assertIs<KoreNavigationResult.InvalidArguments>(result)
        assertEquals("El id debe ser positivo o cero", result.violations.single().message)
    }

    @Test
    fun `el spec rechaza claves sin nombre calificado que comparten nombre simple`() {
        val graph = object : KoreGraph(guards = listOf(Primero.Sesion, Segundo.Sesion)) {}
        val error = assertFailsWith<IllegalStateException> {
            koreGraphSpec("""{"graphs":[{"name":"Principal"}]}""", mapOf("Principal" to graph))
        }
        assertTrue(error.message.orEmpty().contains("Sesion"))
    }

    private fun abrir(route: Any, options: NavOptions = NavOptions()) =
        NavCommand.Navigate("Modelo", "abrir", route, options)

    private fun iniciarKoin(registry: KoreDestinationRegistry = registro()) {
        startKoin {
            modules(module {
                single { registry }
                viewModel { Modelo(get()) }
            })
        }
    }

    private fun registro(onFicha: @Composable (Modelo) -> Unit = {}) = KoreDestinationRegistry(
        listOf(
            destino<Inicio>("inicio") { BasicText("Inicio") },
            destino<Ficha>("ficha") { model ->
                onFicha(model)
                val ficha = model.route<Ficha>()
                BasicText("${ficha.id}: ${ficha.titulo}")
            },
            destino<Seccion>("seccion") { BasicText("Sección") },
            destino<Aviso>("aviso", DestinationKind.Dialog) { BasicText("Aviso") },
            destino<Hoja>("hoja", DestinationKind.BottomSheet) { BasicText("Hoja") },
        ),
    )

    private inline fun <reified R : Any> destino(
        serialName: String,
        kind: DestinationKind = DestinationKind.Screen,
        noinline screen: @Composable (Modelo) -> Unit,
    ): KoreDestination = KoreDestination(
        route = R::class,
        name = requireNotNull(R::class.qualifiedName),
        serialName = serialName,
        graph = Main,
        kind = kind,
        description = "",
        viewModel = Modelo::class,
        decode = { KoreNavigationResult.Navigated(Json.decodeFromString<R>(it)) },
        install = { nav -> koreDestination<R, Modelo>(kind, nav, screen) },
    )

    @Serializable internal data object Inicio
    @Serializable internal data class Ficha(val id: Int, val titulo: String = "Nueva") {
        init {
            check(id >= 0) { "El id debe ser positivo o cero" }
        }
    }
    @Serializable internal data object Seccion
    @Serializable internal data object Aviso
    @Serializable internal data object Hoja
    @Serializable internal data object Manual
    private object Primero { object Sesion : KoreGuardKey }
    private object Segundo { object Sesion : KoreGuardKey }
    private data object Estado : UiState
    private sealed interface Intent : UiIntent
    private class Modelo(handle: SavedStateHandle) : KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado }) {
        @OptIn(KoreInternalApi::class)
        fun abrirAviso() {
            navigatorForAction("Modelo", "abrir", setOf(Aviso::class), emptySet()).navigate(Aviso)
        }
    }
}
