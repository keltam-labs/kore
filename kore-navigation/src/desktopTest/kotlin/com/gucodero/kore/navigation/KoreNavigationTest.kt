package com.gucodero.kore.navigation

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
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
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.UiEffect
import com.gucodero.kore.UiIntent
import com.gucodero.kore.UiState
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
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
            nav.apply(abrir(Inicio, NavOptions(singleTop = true, restoreStack = true)))
            assertTrue(nav.currentDestination?.hasRoute<Inicio>() == true)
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

    private fun abrir(route: Any, options: NavOptions = NavOptions()) =
        NavCommand.Navigate("Modelo", "abrir", route, options)

    private fun iniciarKoin() {
        startKoin {
            modules(module {
                single { registro() }
                viewModel { Modelo(get()) }
            })
        }
    }

    private fun registro() = KoreDestinationRegistry(
        listOf(
            destino<Inicio>("inicio") { BasicText("Inicio") },
            destino<Ficha>("ficha") { model ->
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
    @Serializable internal data class Ficha(val id: Int, val titulo: String = "Nueva")
    @Serializable internal data object Seccion
    @Serializable internal data object Aviso
    @Serializable internal data object Hoja
    @Serializable internal data object Manual
    private data object Estado : UiState
    private sealed interface Intent : UiIntent
    private class Modelo(handle: SavedStateHandle) : KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado })
}
