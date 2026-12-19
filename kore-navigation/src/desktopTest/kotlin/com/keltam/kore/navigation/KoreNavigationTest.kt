package com.keltam.kore.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.lifecycle.SavedStateHandle
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavHostController
import androidx.navigation.compose.DialogNavigator
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import androidx.savedstate.SavedState
import com.keltam.kore.DestinationKind
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.KoreViewModel
import com.keltam.kore.UncaughtIntentErrors
import com.keltam.kore.UiEffect
import com.keltam.kore.UiIntent
import com.keltam.kore.UiState
import com.keltam.kore.compose.OnNavigation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import kotlin.reflect.KClass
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
        UncaughtIntentErrors.uninstall()
        stopKoin()
    }

    @Test
    @OptIn(KoreInternalApi::class)
    fun givenSiblingHosts_whenNavigating_thenHistoryAndActiveViewModelsFollowEachHost() = runComposeUiTest {
        val navigation = KoreNavigation()
        lateinit var mainController: NavHostController
        lateinit var panelController: NavHostController
        lateinit var mainModel: Modelo
        lateinit var panelModel: Modelo
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Inicio>("inicio") { model ->
                    mainModel = model
                    BasicText("Inicio", Modifier.clickable { model.abrir(DetallePanel) })
                },
                destino<Ficha>("ficha") { model ->
                    BasicText("Ficha", Modifier.clickable { model.volver() })
                },
                destino<Seccion>("seccion", guards = listOf(Pantalla::class)) { BasicText("Protegida") },
                destino<Salida>("salida") { BasicText("Salida") },
                destino<PanelInicio>("panel", graph = GrafoPanel) { BasicText("Panel") },
                destino<DetallePanel>("detalle", graph = GrafoPanel) { model ->
                    panelModel = model
                    BasicText("Detalle", Modifier.clickable { model.volver() })
                },
            ),
            guards = listOf(KoreGuardEntry(Pantalla::class) { Guard { GuardResult.Redirect(Salida) } }),
        )
        iniciarKoin(registry)
        setContent {
            mainController = rememberNavController()
            panelController = rememberNavController()
            KoreNavigationScope(registry, navigation) {
                Row {
                    KoreNavHost(Inicio, mainController)
                    KoreNavHost(PanelInicio, panelController, host = Panel)
                }
            }
        }
        onNodeWithText("Inicio").assertIsDisplayed()
        onNodeWithText("Panel").assertIsDisplayed()
        assertTrue(navigation.history.value.isEmpty())
        assertSame(mainModel, navigation.activeScreen(MainHost)?.viewModel)

        onNodeWithText("Inicio").performSemanticsAction(SemanticsActions.OnClick)
        onNodeWithText("Detalle").assertIsDisplayed()
        assertSame(mainModel, navigation.activeScreen(MainHost)?.viewModel)
        val detail = checkNotNull(navigation.activeScreen(Panel))
        assertEquals("detalle", detail.route.type)
        assertSame(panelModel, detail.viewModel)

        onNodeWithText("Detalle").performSemanticsAction(SemanticsActions.OnClick)
        onNodeWithText("Panel").assertIsDisplayed()
        assertIs<KoreNavigationResult.Navigated>(navigation.navigate("ficha", """{"id":17}"""))
        onNodeWithText("Ficha").assertIsDisplayed()
        val ficha = checkNotNull(navigation.activeScreen(MainHost))
        assertEquals(JsonPrimitive(17), ficha.route.arguments["id"])
        assertNotSame(mainModel, ficha.viewModel)

        runOnIdle { assertTrue(mainController.popBackStack()) }
        onNodeWithText("Inicio").assertIsDisplayed()
        assertIs<KoreNavigationResult.Navigated>(navigation.navigate("seccion", "{}"))
        onNodeWithText("Salida").assertIsDisplayed()

        val events = navigation.history.value
        assertEquals(listOf(Panel, Panel, MainHost, MainHost, MainHost), events.map { it.host })
        assertEquals(listOf(
            KoreNavigationCause.Action, KoreNavigationCause.Back, KoreNavigationCause.Text,
            KoreNavigationCause.SystemBack, KoreNavigationCause.GuardRedirect,
        ), events.map { it.cause })
        assertEquals(listOf("inicio", "detalle", "inicio", "ficha", "inicio"), events.map { it.from?.type })
        assertEquals(listOf("detalle", "panel", "ficha", "inicio", "salida"), events.map { it.to.type })
        assertEquals("Modelo", events.first().viewModel)
        assertEquals("abrir", events.first().action)
        assertEquals("volver", events[1].action)
    }

    @Test
    fun givenLinkBeforeMount_whenMainHostMounts_thenOpensAndRecordsDeepLink() = runComposeUiTest {
        val navigation = KoreNavigation()
        val registry = registro()
        iniciarKoin(registry)
        lateinit var controller: NavHostController
        KoreDeepLinks.open("/fichas/42?titulo=Nota")
        setContent {
            controller = rememberNavController()
            KoreNavigationScope(registry, navigation) { KoreNavHost(Inicio, controller) }
        }

        onNodeWithText("42: Nota").assertIsDisplayed()
        assertEquals(KoreNavigationCause.DeepLink, navigation.history.value.single().cause)
        assertEquals("ficha", navigation.history.value.single().to.type)
        runOnIdle { assertTrue(controller.popBackStack()) }
        onNodeWithText("Inicio").assertIsDisplayed()
    }

    @Test
    fun givenHostWithoutItsStartInStack_whenOpeningLink_thenInsertsStartBelowDestination() = runComposeUiTest {
        val navigation = KoreNavigation()
        val registry = KoreDestinationRegistry(listOf(
            destino<Inicio>("inicio") { BasicText("Inicio") },
            destino<Seccion>("seccion") { BasicText("Sección") },
            destino<Ficha>("ficha", deepLink = "fichas/{id}") { BasicText("Ficha") },
        ))
        iniciarKoin(registry)
        lateinit var controller: NavHostController
        setContent {
            controller = rememberNavController()
            KoreNavigationScope(registry, navigation) { KoreNavHost(Inicio, controller) }
        }

        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle {
            controller.navigate(Seccion) { popUpTo(controller.graph.id) { inclusive = true } }
            assertEquals(null, controller.previousBackStackEntry)
        }
        onNodeWithText("Sección").assertIsDisplayed()
        assertEquals(KoreNavigationResult.Navigated(Ficha(5)), navigation.open("fichas/5"))
        onNodeWithText("Ficha").assertIsDisplayed()
        runOnIdle { assertTrue(controller.popBackStack()) }
        onNodeWithText("Inicio").assertIsDisplayed()
    }

    @Test
    fun givenProtectedLink_whenOpening_thenReturnsGuardRedirectAndRecordsDeepLink() = runComposeUiTest {
        val navigation = KoreNavigation()
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Inicio>("inicio") { BasicText("Inicio") },
                destino<Seccion>("seccion", guards = listOf(Pantalla::class), deepLink = "privado") { BasicText("Privado") },
                destino<Salida>("salida") { BasicText("Salida") },
            ),
            guards = listOf(KoreGuardEntry(Pantalla::class) { Guard { GuardResult.Redirect(Salida) } }),
        )
        iniciarKoin(registry)
        setContent {
            KoreNavigationScope(registry, navigation) { KoreNavHost(Inicio) }
        }
        onNodeWithText("Inicio").assertIsDisplayed()
        assertEquals(KoreNavigationResult.UnknownLink, navigation.open("/desconocida"))
        assertEquals(KoreNavigationResult.Navigated(Salida), navigation.open("/privado"))
        onNodeWithText("Salida").assertIsDisplayed()
        assertEquals(KoreNavigationCause.DeepLink, navigation.history.value.single().cause)
        assertEquals("salida", navigation.history.value.single().to.type)
    }

    @Test
    fun givenHost_whenControllerNavigatesDirectly_thenRecordsExternal() = runComposeUiTest {
        val navigation = KoreNavigation()
        val registry = registro()
        iniciarKoin(registry)
        lateinit var controller: NavHostController
        setContent {
            controller = rememberNavController()
            KoreNavigationScope(registry, navigation) { KoreNavHost(Inicio, controller) }
        }
        onNodeWithText("Inicio").assertIsDisplayed()

        runOnIdle { controller.navigate(Ficha(7)) }
        onNodeWithText("7: Nueva").assertIsDisplayed()

        val event = navigation.history.value.single()
        assertEquals(KoreNavigationCause.External, event.cause)
        assertEquals("inicio", event.from?.type)
        assertEquals("ficha", event.to.type)
        assertEquals(JsonPrimitive(7), event.to.arguments["id"])
    }

    @Test
    fun givenHostWithPreviousEntry_whenSystemPops_thenRecordsSystemBack() = runComposeUiTest {
        val navigation = KoreNavigation()
        val registry = registro()
        iniciarKoin(registry)
        lateinit var controller: NavHostController
        setContent {
            controller = rememberNavController()
            KoreNavigationScope(registry, navigation) { KoreNavHost(Inicio, controller) }
        }
        onNodeWithText("Inicio").assertIsDisplayed()
        assertIs<KoreNavigationResult.Navigated>(navigation.navigate("ficha", """{"id":7}"""))
        onNodeWithText("7: Nueva").assertIsDisplayed()

        runOnIdle { assertTrue(controller.popBackStack()) }
        onNodeWithText("Inicio").assertIsDisplayed()

        val event = navigation.history.value.last()
        assertEquals(KoreNavigationCause.SystemBack, event.cause)
        assertEquals("ficha", event.from?.type)
        assertEquals("inicio", event.to.type)
    }

    @Test
    fun givenMoreThanFiftyNavigations_whenReadingHistory_thenReturnsLatestInOrder() = runComposeUiTest {
        val navigation = KoreNavigation()
        val registry = registro()
        iniciarKoin(registry)
        setContent { KoreNavigationScope(registry, navigation) { KoreNavHost(Inicio) } }
        onNodeWithText("Inicio").assertIsDisplayed()

        repeat(55) { id ->
            assertIs<KoreNavigationResult.Navigated>(navigation.navigate("ficha", """{"id":$id}"""))
        }
        val events = navigation.history.value
        assertEquals((5..54).map { JsonPrimitive(it) }, events.map { it.to.arguments["id"] })
        assertEquals((4..53).map { JsonPrimitive(it) }, events.map { it.from?.arguments?.get("id") })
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
        runOnIdle { nav.apply(NavCommand.Back("Modelo", "cerrar", null)) }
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
    fun `restoreStack guarda y restaura las pilas de ambas entradas de menú`() = runComposeUiTest {
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        runOnIdle {
            val restore = NavOptions(restoreStack = true)
            nav.apply(abrir(Ficha(3)))
            nav.apply(abrir(Seccion, restore))
            assertTrue(nav.currentDestination?.hasRoute<Seccion>() == true)
            nav.apply(abrir(Ficha(9)))
            nav.apply(abrir(Inicio, restore))
            assertEquals(Ficha(3), nav.currentBackStackEntry?.toRoute<Ficha>())
            assertTrue(nav.previousBackStackEntry?.destination?.hasRoute<Inicio>() == true)
            nav.apply(abrir(Seccion, restore))
            assertEquals(Ficha(9), nav.currentBackStackEntry?.toRoute<Ficha>())
            assertTrue(nav.previousBackStackEntry?.destination?.hasRoute<Seccion>() == true)
            nav.apply(NavCommand.Back("Modelo", "volver", null))
            assertTrue(nav.currentDestination?.hasRoute<Seccion>() == true)
            nav.apply(NavCommand.Back("Modelo", "volver", null))
            assertTrue(nav.currentDestination?.hasRoute<Inicio>() == true)
        }
    }

    @Test
    fun `una orden del mismo Navigator usa el grafo de la ruta para elegir entre dos hosts`() = runComposeUiTest {
        lateinit var model: Modelo
        lateinit var main: NavHostController
        lateinit var panel: NavHostController
        iniciarKoin(registroHosts { model = it })
        setContent {
            main = rememberNavController()
            panel = rememberNavController()
            KoreNavigationScope {
                Row {
                    KoreNavHost(start = Inicio, navController = main)
                    KoreNavHost(host = Panel, start = PanelInicio, navController = panel)
                }
            }
        }
        runOnIdle { model.abrir(DetallePanel) }
        onNodeWithText("Detalle del panel").assertIsDisplayed()
        runOnIdle {
            assertTrue(main.currentDestination?.hasRoute<Inicio>() == true)
            assertTrue(panel.currentDestination?.hasRoute<DetallePanel>() == true)
        }
    }

    @Test
    fun `el host principal recibe el destino alternativo en tamaño compacto`() = runComposeUiTest {
        lateinit var model: Modelo
        iniciarKoin(registroHosts { model = it })
        setContent {
            CompositionLocalProvider(LocalKoreCompact provides true) { KoreNavHost(start = Inicio) }
        }
        runOnIdle { model.abrir(DetallePanel) }
        onNodeWithText("Detalle del panel").assertIsDisplayed()
    }

    @Test
    fun `cambiar a compacto conserva ambas pilas y redirige la siguiente orden`() = runComposeUiTest {
        val compact = mutableStateOf(false)
        lateinit var main: NavHostController
        lateinit var panel: NavHostController
        lateinit var model: Modelo
        iniciarKoin(registroHosts { model = it })
        setContent {
            main = rememberNavController()
            panel = rememberNavController()
            CompositionLocalProvider(LocalKoreCompact provides compact.value) {
                KoreNavigationScope {
                    Row {
                        KoreNavHost(Inicio, main)
                        KoreNavHost(PanelInicio, panel, host = Panel)
                    }
                }
            }
        }
        runOnIdle { main.apply(abrir(Ficha(3))) }
        val ficha = runOnIdle { main.currentBackStackEntry }
        val inicio = runOnIdle { main.previousBackStackEntry }
        val panelInicio = runOnIdle { panel.currentBackStackEntry }
        runOnIdle { compact.value = true }
        runOnIdle {
            assertEquals(Ficha(3), main.currentBackStackEntry?.toRoute<Ficha>())
            assertSame(ficha, main.currentBackStackEntry)
            assertSame(inicio, main.previousBackStackEntry)
            assertSame(panelInicio, panel.currentBackStackEntry)
            model.abrir(DetallePanel)
        }
        onNodeWithText("Detalle del panel").assertIsDisplayed()
        runOnIdle {
            assertSame(ficha, main.previousBackStackEntry)
            assertSame(panelInicio, panel.currentBackStackEntry)
        }
    }

    @Test
    fun `dos MainHost montados aíslan las órdenes de sus ViewModels`() = runComposeUiTest {
        lateinit var first: NavHostController
        lateinit var second: NavHostController
        lateinit var model: Modelo
        iniciarKoin(registro(onFicha = { if (it.route<Ficha>().id == 1) model = it }))
        setContent {
            first = rememberNavController()
            second = rememberNavController()
            Row {
                KoreNavHost(Ficha(1), first)
                KoreNavHost(Ficha(2), second)
            }
        }
        onNodeWithText("1: Nueva").assertIsDisplayed()
        runOnIdle { model.abrir(Seccion) }
        onNodeWithText("Sección").assertIsDisplayed()
        runOnIdle { assertEquals(Ficha(2), second.currentBackStackEntry?.toRoute<Ficha>()) }
    }

    @Test
    fun givenInitialLinkToSibling_whenItsStartGuardSuspends_thenDeliversAfterMount() = runComposeUiTest {
        val checkingStart = CompletableDeferred<Unit>()
        val allowStart = CompletableDeferred<Unit>()
        val deepLinks = KoreDeepLinkQueue { "/detalle-panel" }
        val navigation = KoreNavigation()
        var historyBound = false
        lateinit var panel: NavHostController
        val registry = KoreDestinationRegistry(listOf(
            destino<Inicio>("inicio", deepLink = "inicio") { BasicText("Inicio") },
            destino<PanelInicio>("panel", graph = GrafoPanel, guards = listOf(Pantalla::class)) {
                BasicText("Inicio del panel")
            },
            destino<DetallePanel>("detalle-panel", graph = GrafoPanel, deepLink = "detalle-panel") {
                BasicText("Detalle del panel")
            },
        ), guards = listOf(KoreGuardEntry(Pantalla::class) {
            Guard {
                checkingStart.complete(Unit)
                allowStart.await()
                GuardResult.Allow
            }
        }))
        iniciarKoin(registry)
        setContent {
            CompositionLocalProvider(
                LocalKoreBrowserHistoryBinder provides { _, _ -> historyBound = true },
                LocalKoreDeepLinkQueue provides deepLinks,
            ) {
                KoreNavigationScope(registry, navigation) {
                    Row {
                        KoreNavHost(Inicio)
                        panel = rememberNavController()
                        KoreNavHost(PanelInicio, panel, host = Panel)
                    }
                }
            }
        }

        waitUntil { checkingStart.isCompleted }
        onNodeWithText("Inicio").assertIsDisplayed()
        onNodeWithText("Detalle del panel").assertDoesNotExist()
        runOnIdle {
            assertTrue(historyBound)
            allowStart.complete(Unit)
        }

        waitUntil { navigation.history.value.any { it.cause == KoreNavigationCause.DeepLink } }
        onNodeWithText("Detalle del panel").assertIsDisplayed()
        runOnIdle {
            assertEquals(DetallePanel, panel.currentBackStackEntry?.toRoute<DetallePanel>())
            assertEquals(PanelInicio, panel.previousBackStackEntry?.toRoute<PanelInicio>())
            assertEquals(Panel, navigation.history.value.single { it.cause == KoreNavigationCause.DeepLink }.host)
            assertTrue(historyBound)
        }
    }

    @Test
    fun givenMissingHost_whenInitialLinkWaits_thenProcessesOtherLinksAndRetriesAfterUnmount() = runComposeUiTest {
        val mounted = mutableStateOf(true)
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        var bindings = 0
        var urlReads = 0
        val deepLinks = KoreDeepLinkQueue {
            urlReads++
            "/detalle-panel"
        }
        val registry = KoreDestinationRegistry(listOf(
            destino<Inicio>("inicio") { BasicText("Inicio") },
            destino<Salida>("salida", deepLink = "salida") { BasicText("Salida") },
            destino<DetallePanel>("detalle-panel", graph = GrafoPanel, deepLink = "detalle-panel") {},
        ))
        iniciarKoin(registry)
        val bindHistory: suspend (NavController, KoreHostRouter) -> Unit = { _, _ -> bindings++ }
        setContent {
            CompositionLocalProvider(
                LocalKoreBrowserHistoryBinder provides bindHistory,
                LocalKoreDeepLinkQueue provides deepLinks,
            ) {
                if (mounted.value) KoreNavHost(Inicio, registry = registry)
            }
        }

        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle {
            assertEquals(1, bindings)
            assertEquals(1, urlReads)
            deepLinks.open("/salida")
        }
        onNodeWithText("Salida").assertIsDisplayed()
        runOnIdle {
            assertTrue(errors.isEmpty())
            mounted.value = false
        }
        onNodeWithText("Salida").assertDoesNotExist()

        runOnIdle { mounted.value = true }
        onNodeWithText("Inicio").assertIsDisplayed()
        waitUntil(timeoutMillis = DEEP_LINK_HOST_TIMEOUT_MS + 3_000) { errors.isNotEmpty() }
        runOnIdle {
            assertEquals(2, bindings)
            assertEquals(1, urlReads)
            assertTrue(errors.single().message.orEmpty().contains("no se montó"))
        }
    }

    @Test
    fun givenNestedHosts_whenMountingAgain_thenOnlyOuterHostUsesBrowserHistory() = runComposeUiTest {
        val mounted = mutableStateOf(true)
        var initialUrl = "/fichas/42?titulo=Nota"
        var urlReads = 0
        val deepLinks = KoreDeepLinkQueue {
            urlReads++
            initialUrl
        }
        val bound = mutableListOf<NavController>()
        val bindHistory: suspend (NavController, KoreHostRouter) -> Unit = { controller, _ ->
            bound.add(controller)
        }
        lateinit var outer: NavHostController
        lateinit var inner: NavHostController
        val registry = KoreDestinationRegistry(listOf(
            destino<Inicio>("inicio") { BasicText("Inicio") },
            destino<Ficha>("ficha", deepLink = "fichas/{id}") {
                inner = rememberNavController()
                KoreNavHost(Seccion, inner)
            },
            destino<Seccion>("seccion") { BasicText("Host anidado") },
            destino<Salida>("salida") { BasicText("Salida anidada") },
        ))
        iniciarKoin(registry)
        setContent {
            CompositionLocalProvider(
                LocalKoreBrowserHistoryBinder provides bindHistory,
                LocalKoreDeepLinkQueue provides deepLinks,
            ) {
                if (mounted.value) {
                    outer = rememberNavController()
                    KoreNavHost(Inicio, outer, registry = registry)
                }
            }
        }

        onNodeWithText("Host anidado").assertIsDisplayed()
        val firstOuter = runOnIdle {
            assertEquals(Ficha(42, "Nota"), outer.currentBackStackEntry?.toRoute<Ficha>())
            assertEquals(Inicio, outer.previousBackStackEntry?.toRoute<Inicio>())
            assertEquals(listOf<NavController>(outer), bound)
            assertEquals(1, urlReads)
            inner.navigate(Salida)
            outer
        }
        onNodeWithText("Salida anidada").assertIsDisplayed()
        runOnIdle {
            assertEquals(Ficha(42, "Nota"), firstOuter.currentBackStackEntry?.toRoute<Ficha>())
            assertEquals(listOf<NavController>(firstOuter), bound)
            mounted.value = false
        }
        onNodeWithText("Salida anidada").assertDoesNotExist()

        runOnIdle {
            initialUrl = "/fichas/8"
            mounted.value = true
        }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle {
            assertNotSame(firstOuter, outer)
            assertEquals(Inicio, outer.currentBackStackEntry?.toRoute<Inicio>())
            assertEquals(listOf<NavController>(firstOuter, outer), bound)
            assertEquals(1, urlReads)
        }
    }

    @Test
    fun `el router reporta los errores del controlador`() = runComposeUiTest {
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        val registry = registroHosts {}
        iniciarKoin(registry)
        lateinit var nav: NavHostController
        lateinit var router: KoreHostRouter
        setContent {
            nav = rememberNavController()
            val scope = rememberCoroutineScope()
            router = remember(registry, scope) { KoreHostRouter(registry, scope) { false } }
            KoreNavHost(Inicio, nav)
        }
        lateinit var unmount: () -> Unit
        runOnIdle {
            unmount = router.mount(MainHost, nav)
            router.dispatch(nav, abrir(Manual))
        }
        waitUntil { errors.isNotEmpty() }
        runOnIdle {
            assertIs<IllegalArgumentException>(errors.single())
            unmount()
        }
    }

    @Test
    fun `reporta el host sin montar y sigue atendiendo órdenes`() = runComposeUiTest {
        lateinit var model: Modelo
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        iniciarKoin(registroHosts { model = it })
        setContent { KoreNavHost(start = Inicio) }
        runOnIdle { model.abrir(DetallePanel) }
        runOnIdle {
            assertTrue(errors.single().message.orEmpty().contains("no está montado"))
            model.abrir(Seccion)
        }
        onNodeWithText("Sección").assertIsDisplayed()
    }

    @Test
    fun `rechaza el inicio asignado a otro host`() {
        iniciarKoin(registroHosts {})
        val error = assertFailsWith<IllegalArgumentException> {
            runComposeUiTest {
                setContent { KoreNavHost(start = Inicio, host = Panel) }
                waitForIdle()
            }
        }
        assertTrue(error.message.orEmpty().contains("no pertenece al host"))
    }

    @Test
    fun `el ViewModel de la Shell cambia de entrada de menú con restoreStack`() = runComposeUiTest {
        iniciarKoin(KoreDestinationRegistry(
            listOf(
                destino<Inicio>("inicio", graph = ConMarco) { BasicText("Inicio") },
                destino<Seccion>("seccion", graph = ConMarco) { BasicText("Sección") },
            ),
            shells = listOf(KoreShellEntry(Marco::class) { content ->
                val menu = koinViewModel<Modelo>()
                menu.NavigateWithKore()
                Row {
                    BasicText("Abrir sección", Modifier.clickable { menu.abrir(Seccion, restaurarPila = true) })
                    content()
                }
            }),
        ))
        setContent { KoreNavHost(Inicio) }

        onNodeWithText("Inicio").assertIsDisplayed()
        // Ejecuta el onClick en el hilo de UI con el dispatcher no confinado de runComposeUiTest.
        onNodeWithText("Abrir sección").performSemanticsAction(SemanticsActions.OnClick)
        onNodeWithText("Sección").assertIsDisplayed()
        onNodeWithText("Inicio").assertDoesNotExist()
    }

    @Test
    fun `el host propio conserva su composición y reutiliza la Shell hasta NoShell`() = runComposeUiTest {
        lateinit var nav: NavHostController
        var shells = 0
        var hosts = 0
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Inicio>("inicio", graph = ConMarco) { BasicText("Inicio") },
                destino<Seccion>("seccion", graph = ConMarco) { BasicText("Sección") },
                destino<Manual>("fuera", graph = ConMarco, shell = null) { BasicText("Fuera") },
            ),
            shells = listOf(KoreShellEntry(Marco::class) { content ->
                val instance = remember { ++shells }
                Row { BasicText("Shell $instance"); content() }
            }),
        )
        iniciarKoin(registry)
        setContent {
            nav = rememberNavController()
            KoreShellHost(nav) {
                val instance = remember { ++hosts }
                BasicText("Host $instance")
                NavHost(nav, Inicio) { koreDestinations(ConMarco, nav, registry) }
            }
        }
        onNodeWithText("Shell 1").assertIsDisplayed()
        runOnIdle { nav.apply(abrir(Seccion)) }
        onNodeWithText("Sección").assertIsDisplayed()
        onNodeWithText("Shell 1").assertIsDisplayed()
        runOnIdle { nav.apply(abrir(Manual)) }
        onNodeWithText("Fuera").assertIsDisplayed()
        onNodeWithText("Shell 1").assertDoesNotExist()
        onNodeWithText("Host 1").assertIsDisplayed()
        runOnIdle { nav.popBackStack() }
        onNodeWithText("Sección").assertIsDisplayed()
        onNodeWithText("Shell 2").assertIsDisplayed()
        onNodeWithText("Host 1").assertIsDisplayed()
        runOnIdle { assertEquals(1, hosts) }
    }

    @Test
    fun `un diálogo y una hoja de otro grafo conservan la instancia de Shell`() = runComposeUiTest {
        lateinit var nav: NavHostController
        var shells = 0
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Inicio>("inicio", graph = ConMarco) { BasicText("Inicio") },
                destino<Aviso>("aviso", DestinationKind.Dialog, ConTransicion) { BasicText("Aviso") },
                destino<Hoja>("hoja", DestinationKind.BottomSheet, ConTransicion) { BasicText("Hoja") },
            ),
            shells = listOf(KoreShellEntry(Marco::class) { content ->
                val instance = remember { ++shells }
                Row { BasicText("Shell $instance"); content() }
            }),
        )
        assertNull(registry.transition(registry.destinations[1]))
        assertNull(registry.transition(registry.destinations[2]))
        iniciarKoin(registry)
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        onNodeWithText("Shell 1").assertIsDisplayed()
        runOnIdle { nav.apply(abrir(Aviso)) }
        onNodeWithText("Aviso").assertIsDisplayed()
        onNodeWithText("Shell 1").assertExists()
        runOnIdle { nav.apply(abrir(Hoja)) }
        onNodeWithText("Hoja").assertIsDisplayed()
        onNodeWithText("Shell 1").assertExists()
        runOnIdle {
            nav.popBackStack()
            nav.popBackStack()
        }
        onNodeWithText("Shell 1").assertIsDisplayed()
        runOnIdle { assertEquals(1, shells) }
    }

    @Test
    fun `el registro exige la Shell de un grafo aunque su única pantalla tenga NoShell`() {
        val error = assertFailsWith<IllegalArgumentException> {
            KoreDestinationRegistry(listOf(destino<Inicio>("inicio", graph = ConMarco, shell = null) {}))
        }
        assertTrue(error.message.orEmpty().contains("Falta la implementación de Shell"))
    }

    @Test
    fun `aplica la transición de pantalla antes que la de grafo y la de host`() = runComposeUiTest {
        val events = mutableSetOf<String>()
        fun transition(label: String) = object : NavTransition {
            override fun AnimatedContentTransitionScope<NavBackStackEntry>.enter(): EnterTransition {
                events += label
                return EnterTransition.None
            }
        }
        iniciarKoin(KoreDestinationRegistry(
            listOf(
                destino<Inicio>("inicio") { BasicText("Inicio") },
                destino<Seccion>("seccion", graph = ConTransicion) { BasicText("Sección") },
                destino<Manual>("pantalla", graph = ConTransicion, transition = AnimacionPantalla::class) { BasicText("Pantalla") },
                destino<Ficha>("ficha") { BasicText("Ficha") },
            ),
            transitions = listOf(
                KoreTransitionEntry(AnimacionGrafo::class, transition("grafo")),
                KoreTransitionEntry(AnimacionPantalla::class, transition("pantalla")),
            ),
        ))
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(start = Inicio, navController = nav, transition = transition("host"))
        }
        fun comprobar(route: Any, text: String, expected: String) {
            runOnIdle { events.clear(); nav.apply(abrir(route)) }
            onNodeWithText(text).assertIsDisplayed()
            runOnIdle { assertEquals(setOf(expected), events) }
        }
        comprobar(Seccion, "Sección", "grafo")
        comprobar(Manual, "Pantalla", "pantalla")
        comprobar(Ficha(1), "Ficha", "host")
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
    @OptIn(KoreInternalApi::class)
    fun `el spec califica dos claves que comparten nombre simple`() {
        val graph = object : KoreGraph(guards = listOf(Primero.Sesion, Segundo.Sesion)) {}
        val names = mapOf<KClass<*>, String>(
            Primero.Sesion::class to "Primero.Sesion",
            Segundo.Sesion::class to "Segundo.Sesion",
        )
        val json = koreGraphSpec("""{"graphs":[{"name":"Principal"}]}""", mapOf("Principal" to graph), names)
        val guards = Json.parseToJsonElement(json).jsonObject.getValue("graphs").jsonArray.single()
            .jsonObject.getValue("guards").jsonArray.map { it.jsonPrimitive.content }
        assertEquals(listOf("Primero.Sesion", "Segundo.Sesion"), guards)
    }

    @Test
    @OptIn(KoreInternalApi::class)
    fun `el spec usa nombres integrados y recurre al nombre simple para claves sin registrar`() {
        val graph = object : KoreGraph(guards = listOf(Primero.Sesion)) {}
        val json = koreGraphSpec("""{"graphs":[{"name":"Principal"}]}""", mapOf("Principal" to graph))
        val result = Json.parseToJsonElement(json).jsonObject.getValue("graphs").jsonArray.single().jsonObject
        assertEquals("com.keltam.kore.navigation.MainHost", result.getValue("host").jsonPrimitive.content)
        assertEquals("Sesion", result.getValue("guards").jsonArray.single().jsonPrimitive.content)
    }

    @Test
    @OptIn(KoreInternalApi::class)
    fun `el spec rechaza claves sin registrar con el mismo nombre simple`() {
        val graph = object : KoreGraph(guards = listOf(Primero.Sesion, Segundo.Sesion)) {}
        val error = assertFailsWith<IllegalStateException> {
            koreGraphSpec("""{"graphs":[{"name":"Principal"}]}""", mapOf("Principal" to graph))
        }
        assertTrue(error.message.orEmpty().contains("claves de navegación distintas con el mismo nombre: Sesion"))
    }

    private fun abrir(route: Any, options: NavOptions = NavOptions()) =
        NavCommand.Navigate("Modelo", "abrir", route, options)

    @Test
    fun `el start ejecuta guards de grafo y pantalla antes de dibujar`() = runComposeUiTest {
        val checks = mutableListOf<String>()
        val registry = KoreDestinationRegistry(
            listOf(destino<Inicio>("inicio", graph = Protegido, guards = listOf(Pantalla::class, Grafo::class)) {
                assertEquals(listOf("grafo", "pantalla"), checks)
                BasicText("Inicio")
            }),
            guards = listOf(
                KoreGuardEntry(Grafo::class) { Guard { checks.add("grafo"); GuardResult.Allow } },
                KoreGuardEntry(Pantalla::class) { Guard { checks.add("pantalla"); GuardResult.Allow } },
            ),
        )
        iniciarKoin(registry)
        setContent { KoreNavHost(Inicio) }
        onNodeWithText("Inicio").assertIsDisplayed()
    }

    @Test
    fun `el registro rechaza una clave de guard de grafo sin implementación`() {
        val error = assertFailsWith<IllegalArgumentException> {
            KoreDestinationRegistry(listOf(destino<Inicio>("inicio", graph = Protegido) {}))
        }
        assertTrue("Protegido" in error.message.orEmpty())
        assertTrue("Grafo" in error.message.orEmpty())
    }

    @Test
    fun `navega por texto con guards suspendidos y redirige limpiando la pila`() = runComposeUiTest {
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val results = mutableListOf<KoreNavigationResult>()
        var redirectChecks = 0
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Inicio>("inicio") { BasicText("Inicio") },
                destino<Ficha>("ficha") { BasicText("Ficha") },
                destino<Seccion>("seccion", graph = Protegido) { BasicText("Protegido") },
                destino<Salida>("salida", guards = listOf(Pantalla::class)) { BasicText("Salida") },
            ),
            guards = listOf(
                KoreGuardEntry(Grafo::class) { Guard {
                    entered.complete(Unit)
                    withContext(Dispatchers.Default) { gate.await() }
                    GuardResult.Redirect(Salida)
                } },
                KoreGuardEntry(Pantalla::class) { Guard { redirectChecks++; GuardResult.Allow } },
            ),
        )
        iniciarKoin(registry)
        val navigation = KoreNavigation()
        lateinit var scope: CoroutineScope
        lateinit var nav: NavHostController
        setContent {
            scope = rememberCoroutineScope()
            nav = rememberNavController()
            KoreNavigationScope(registry, navigation) { KoreNavHost(Inicio, nav) }
        }
        runOnIdle {
            val uiThread = Thread.currentThread()
            nav.addOnDestinationChangedListener { _, _, _ -> assertSame(uiThread, Thread.currentThread()) }
            scope.launch {
                results.add(navigation.navigate("inexistente", "{}"))
                results.add(navigation.navigate("ficha", "{}"))
                results.add(navigation.navigate("ficha", """{"id":1}"""))
                results.add(withContext(Dispatchers.Default) { navigation.navigate("seccion", "{}") })
            }
        }
        waitUntil { entered.isCompleted }
        onNodeWithText("Ficha").assertIsDisplayed()
        runOnIdle { gate.complete(Unit) }
        waitUntil { results.size == 4 }
        onNodeWithText("Salida").assertIsDisplayed()
        runOnIdle {
            assertNull(nav.previousBackStackEntry)
            assertEquals(1, redirectChecks)
            assertEquals(KoreNavigationResult.UnknownRoute, results[0])
            assertIs<KoreNavigationResult.InvalidArguments>(results[1])
            assertEquals(KoreNavigationResult.Navigated(Ficha(1)), results[2])
            assertEquals(KoreNavigationResult.Navigated(Salida), results[3])
        }
    }

    @Test
    fun `revalida la entrada activa y detecta un ciclo de redirects`() = runComposeUiTest {
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        val navigation = KoreNavigation()
        var redirect: GuardResult = GuardResult.Allow
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Inicio>("inicio", graph = Protegido) { BasicText("Inicio") },
                destino<Salida>("salida", guards = listOf(Pantalla::class)) { BasicText("Salida") },
            ),
            guards = listOf(
                KoreGuardEntry(Grafo::class) { Guard {
                    if (redirect != GuardResult.Allow) navigation.revalidate()
                    redirect
                } },
                KoreGuardEntry(Pantalla::class) { Guard {
                    GuardResult.Allow
                } },
            ),
        )
        iniciarKoin(registry)
        lateinit var scope: CoroutineScope
        setContent {
            scope = rememberCoroutineScope()
            KoreNavigationScope(registry, navigation) { KoreNavHost(Inicio) }
        }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle {
            redirect = GuardResult.Redirect(Inicio)
            scope.launch { navigation.revalidate() }
        }
        waitUntil { errors.isNotEmpty() }
        runOnIdle {
            assertTrue("Ciclo de redirects" in errors.single().message.orEmpty())
            redirect = GuardResult.Redirect(Salida)
            scope.launch { navigation.revalidate() }
        }
        onNodeWithText("Salida").assertIsDisplayed()
    }

    @Test
    @OptIn(KoreInternalApi::class)
    fun `entrega el resultado en orden y reporta un intent incompatible`() = runComposeUiTest {
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        val received = mutableListOf<Intent>()
        lateinit var receiver: Modelo
        lateinit var nav: NavHostController
        val registry = KoreDestinationRegistry(listOf(
            destino<Inicio>("inicio") { receiver = it; BasicText("Inicio") },
            destino<Seccion>("seccion") { BasicText("Sección") },
        ))
        iniciarKoin(registry) { model ->
            model.bindKoreIntents(null, { it is Intent }) {
                assertTrue(nav.currentDestination?.hasRoute<Inicio>() == true)
                received.add(it)
            }
        }
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle { nav.apply(abrir(Seccion)) }
        onNodeWithText("Sección").assertIsDisplayed()
        runOnIdle {
            nav.apply(NavCommand.Back("Productor", "cerrar", Intent.Recibido))
            receiver.execUiIntent(Intent.Posterior)
        }
        waitUntil { received.size == 2 }
        runOnIdle {
            assertEquals(listOf(Intent.Recibido, Intent.Posterior), received)
            nav.apply(abrir(Seccion))
        }
        onNodeWithText("Sección").assertIsDisplayed()
        runOnIdle {
            nav.apply(NavCommand.Back("Productor", "cerrar", Unit))
            assertTrue("Productor.cerrar" in errors.single().message.orEmpty())
        }
    }

    @Test
    fun `koreDestinations comprueba un guard de pantalla en un NavHost propio`() = runComposeUiTest {
        val registry = registroProtegido { GuardResult.Redirect(Salida) }
        iniciarKoin(registry)
        setContent {
            val nav = rememberNavController()
            NavHost(nav, Seccion) { koreDestinations(Main, nav, registry) }
        }
        onNodeWithText("Salida").assertIsDisplayed()
        onNodeWithText("Protegida").assertDoesNotExist()
    }

    @Test
    fun `al cerrar un diálogo se revalida la pantalla que estaba debajo`() = runComposeUiTest {
        var decision: GuardResult = GuardResult.Allow
        var checks = 0
        val registry = registroProtegido { checks++; decision }
        iniciarKoin(registry)
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Seccion, nav)
        }
        onNodeWithText("Protegida").assertIsDisplayed()
        runOnIdle { nav.navigate(Aviso) }
        onNodeWithText("Aviso").assertIsDisplayed()
        onNodeWithText("Protegida").assertExists()
        runOnIdle {
            assertEquals(1, checks)
            decision = GuardResult.Redirect(Salida)
            nav.popBackStack()
        }
        onNodeWithText("Salida").assertIsDisplayed()
        runOnIdle { assertEquals(2, checks) }
    }

    @Test
    fun `una pantalla autorizada se ve debajo de un diálogo restaurado`() = runComposeUiTest {
        var checks = 0
        val registry = registroProtegido { checks++; GuardResult.Allow }
        iniciarKoin(registry)
        lateinit var nav: NavHostController
        val restored = mutableStateOf<SavedState?>(null)
        setContent {
            val state = restored.value
            key(state != null) {
                nav = rememberNavController()
                remember(nav) { state?.let(nav::restoreState) }
                KoreNavHost(Inicio, nav)
            }
        }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle { nav.navigate(Seccion) }
        onNodeWithText("Protegida").assertIsDisplayed()
        runOnIdle { nav.navigate(Aviso) }
        onNodeWithText("Aviso").assertIsDisplayed()
        runOnIdle { restored.value = checkNotNull(nav.saveState()) }
        onNodeWithText("Aviso").assertIsDisplayed()
        onNodeWithText("Protegida").assertExists()
        runOnIdle { assertEquals(1, checks) }
    }

    @Test
    fun `espera la composición del receptor para entregar un resultado`() = runComposeUiTest {
        val received = mutableListOf<Intent>()
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        iniciarKoin(registro()) { model -> bindResults(model, received) }
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle {
            nav.navigate(Seccion)
            nav.navigate(Ficha(1))
            nav.apply(NavCommand.Back("Productor", "cerrar", Intent.Recibido))
            assertTrue(errors.isEmpty())
            assertTrue(received.isEmpty())
        }
        waitUntil { received.isNotEmpty() }
        onNodeWithText("Sección").assertIsDisplayed()
        runOnIdle {
            assertEquals(listOf<Intent>(Intent.Recibido), received)
            assertTrue(errors.isEmpty())
        }
    }

    @Test
    fun `un redirect de atrás reporta el resultado descartado y usa el host de la ruta final`() = runComposeUiTest {
        val received = mutableListOf<Intent>()
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        var decision: GuardResult = GuardResult.Allow
        lateinit var navigate: (NavCommand) -> Unit
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Seccion>("seccion", guards = listOf(Pantalla::class)) { BasicText("Protegida") },
                destino<Inicio>("inicio") { navigate = LocalKoreNavigation.current; BasicText("Inicio") },
                destino<PanelInicio>("panel", graph = GrafoPanel) { BasicText("Panel") },
                destino<DetallePanel>("detalle", graph = GrafoPanel) { BasicText("Detalle") },
            ),
            guards = listOf(KoreGuardEntry(Pantalla::class) { Guard { decision } }),
        )
        iniciarKoin(registry) { model -> bindResults(model, received) }
        lateinit var main: NavHostController
        lateinit var panel: NavHostController
        setContent {
            main = rememberNavController()
            panel = rememberNavController()
            KoreNavigationScope(registry) {
                Row {
                    KoreNavHost(Seccion, main)
                    KoreNavHost(PanelInicio, panel, host = Panel)
                }
            }
        }
        onNodeWithText("Protegida").assertIsDisplayed()
        runOnIdle { main.navigate(Inicio) }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle {
            decision = GuardResult.Redirect(DetallePanel)
            navigate(NavCommand.Back("Productor", "cerrar", Intent.Recibido))
        }
        onNodeWithText("Detalle").assertIsDisplayed()
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle {
            assertNull(panel.previousBackStackEntry)
            assertTrue(main.previousBackStackEntry?.destination?.hasRoute<Seccion>() == true)
            assertTrue("descartó el resultado" in errors.single().message.orEmpty())
            assertTrue(received.isEmpty())
        }
    }

    @Test
    fun givenReentrantGuard_whenItInvalidatesAnOrder_thenOnlyTheAppliedNavigationEntersHistory() = runComposeUiTest {
        val navigation = KoreNavigation()
        val done = CompletableDeferred<KoreNavigationResult>()
        val registry = registroProtegido {
            navigation.revalidate()
            assertEquals(KoreNavigationResult.Navigated(Salida), navigation.navigate("salida", "{}"))
            GuardResult.Allow
        }
        iniciarKoin(registry)
        lateinit var scope: CoroutineScope
        setContent {
            scope = rememberCoroutineScope()
            KoreNavigationScope(registry, navigation) { KoreNavHost(Inicio) }
        }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle { scope.launch { done.complete(navigation.navigate("seccion", "{}")) } }
        waitUntil { done.isCompleted }
        onNodeWithText("Salida").assertIsDisplayed()
        assertEquals(KoreNavigationResult.Cancelled, done.await())
        assertEquals("salida", navigation.history.value.single().to.type)
    }

    @Test
    fun `el redirect del inicio usa el host hermano`() = runComposeUiTest {
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Seccion>("seccion", guards = listOf(Pantalla::class)) { BasicText("Protegida") },
                destino<PanelInicio>("panel", graph = GrafoPanel) { BasicText("Panel") },
                destino<DetallePanel>("detalle", graph = GrafoPanel) { BasicText("Detalle") },
            ),
            guards = listOf(KoreGuardEntry(Pantalla::class) { Guard { GuardResult.Redirect(DetallePanel) } }),
        )
        iniciarKoin(registry)
        setContent {
            KoreNavigationScope(registry) {
                Row {
                    KoreNavHost(Seccion)
                    KoreNavHost(PanelInicio, host = Panel)
                }
            }
        }
        onNodeWithText("Detalle").assertIsDisplayed()
        onNodeWithText("Panel").assertDoesNotExist()
        onNodeWithText("Protegida").assertDoesNotExist()
    }

    @Test
    fun `un guard que lanza en el inicio reporta el error y monta el host`() = runComposeUiTest {
        val failure = IllegalStateException("Fallo del guard inicial")
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        iniciarKoin(registroProtegido { throw failure })
        setContent { KoreNavHost(Seccion) }
        onNodeWithText("Protegida").assertIsDisplayed()
        runOnIdle { assertMismoError(failure, errors.single()) }
    }

    @Test
    fun `un guard que lanza en el inicio de un NavHost propio deja ver el inicio`() = runComposeUiTest {
        val failure = IllegalStateException("Fallo del guard inicial")
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        val registry = registroProtegido { throw failure }
        iniciarKoin(registry)
        setContent {
            val nav = rememberNavController()
            NavHost(nav, Seccion) { koreDestinations(Main, nav, registry) }
        }
        onNodeWithText("Protegida").assertIsDisplayed()
        runOnIdle { assertMismoError(failure, errors.single()) }
    }

    @Test
    fun givenFailingGuard_whenNavigating_thenFailureKeepsTheScreenAndHistory() = runComposeUiTest {
        val failure = IllegalStateException("Fallo del guard")
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        val navigation = KoreNavigation()
        val registry = registroProtegido { throw failure }
        iniciarKoin(registry)
        lateinit var router: KoreHostRouter
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavigationScope(registry, navigation) {
                router = checkNotNull(LocalKoreHostRouter.current)
                KoreNavHost(Inicio, nav)
            }
        }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle { router.dispatch(nav, abrir(Seccion)) }
        waitUntil { errors.isNotEmpty() }
        val result = navigation.navigate("seccion", "{}")
        assertMismoError(failure, assertIs<KoreNavigationResult.Failed>(result).error)
        assertTrue(navigation.history.value.isEmpty())
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle { assertMismoError(failure, errors.single()) }
    }

    @Test
    fun `navegar por texto distingue host sin montar ciclo y cancelación`() = runComposeUiTest {
        var result: GuardResult = GuardResult.Redirect(Seccion)
        var cancelled = false
        val navigation = KoreNavigation()
        val registry = registroProtegido {
            if (cancelled) throw CancellationException("Guard cancelado")
            result
        }
        iniciarKoin(registry)
        assertIs<KoreNavigationResult.Failed>(navigation.navigate("seccion", "{}"))
        setContent { KoreNavigationScope(registry, navigation) { KoreNavHost(Inicio) } }
        onNodeWithText("Inicio").assertIsDisplayed()
        val cycle = assertIs<KoreNavigationResult.Failed>(navigation.navigate("seccion", "{}"))
        assertTrue("Ciclo de redirects" in cycle.error.message.orEmpty())
        runOnIdle {
            result = GuardResult.Allow
            cancelled = true
        }
        assertFailsWith<CancellationException> { navigation.navigate("seccion", "{}") }
        onNodeWithText("Inicio").assertIsDisplayed()
    }

    @Test
    @OptIn(KoreInternalApi::class)
    fun givenSavedGuardedScreen_whenRestored_thenActiveScreenWaitsForApproval() = runComposeUiTest {
        val navigation = KoreNavigation()
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        var suspendGuard = false
        lateinit var nav: NavHostController
        val registry = registroProtegido {
            if (suspendGuard) {
                entered.complete(Unit)
                resume.await()
            }
            GuardResult.Allow
        }
        iniciarKoin(registry)
        setContent {
            nav = rememberNavController()
            KoreNavigationScope(registry, navigation) { KoreNavHost(Inicio, nav) }
        }
        onNodeWithText("Inicio").assertIsDisplayed()
        assertEquals(KoreNavigationResult.Navigated(Seccion), navigation.navigate("seccion", "{}"))
        onNodeWithText("Protegida").assertIsDisplayed()
        val model = checkNotNull(navigation.activeScreen(MainHost)?.viewModel)
        runOnIdle { assertTrue(nav.popBackStack(Inicio, inclusive = false, saveState = true)) }
        onNodeWithText("Inicio").assertIsDisplayed()

        runOnIdle {
            suspendGuard = true
            nav.navigate(Seccion) { restoreState = true }
        }
        waitUntil { entered.isCompleted }
        assertNull(navigation.activeScreen(MainHost))
        onNodeWithText("Protegida").assertDoesNotExist()

        runOnIdle { resume.complete(Unit) }
        onNodeWithText("Protegida").assertIsDisplayed()
        assertSame(model, navigation.activeScreen(MainHost)?.viewModel)
    }

    @Test
    @OptIn(KoreInternalApi::class)
    fun givenGuardedScreen_whenRedirectedToAnotherHost_thenActiveScreenHidesDeniedEntry() = runComposeUiTest {
        val navigation = KoreNavigation()
        var decision: GuardResult = GuardResult.Allow
        lateinit var main: NavHostController
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Seccion>("seccion", guards = listOf(Pantalla::class)) { BasicText("Protegida") },
                destino<PanelInicio>("panel", graph = GrafoPanel) { BasicText("Panel") },
                destino<DetallePanel>("detalle", graph = GrafoPanel) { BasicText("Detalle") },
            ),
            guards = listOf(KoreGuardEntry(Pantalla::class) { Guard { decision } }),
        )
        iniciarKoin(registry)
        setContent {
            main = rememberNavController()
            KoreNavigationScope(registry, navigation) {
                Row {
                    KoreNavHost(Seccion, main)
                    KoreNavHost(PanelInicio, host = Panel)
                }
            }
        }
        onNodeWithText("Protegida").assertIsDisplayed()
        checkNotNull(navigation.activeScreen(MainHost)?.viewModel)

        runOnIdle { decision = GuardResult.Redirect(DetallePanel) }
        navigation.revalidate()
        onNodeWithText("Detalle").assertIsDisplayed()
        onNodeWithText("Protegida").assertDoesNotExist()
        runOnIdle { assertTrue(main.currentBackStackEntry?.destination?.hasRoute<Seccion>() == true) }
        assertNull(navigation.activeScreen(MainHost))
        assertEquals("detalle", navigation.activeScreen(Panel)?.route?.type)
    }

    private fun registroProtegido(check: suspend () -> GuardResult) = KoreDestinationRegistry(
        listOf(
            destino<Inicio>("inicio") { BasicText("Inicio") },
            destino<Seccion>("seccion", guards = listOf(Pantalla::class)) { BasicText("Protegida") },
            destino<Salida>("salida") { BasicText("Salida") },
            destino<Aviso>("aviso", DestinationKind.Dialog) { BasicText("Aviso") },
        ),
        guards = listOf(KoreGuardEntry(Pantalla::class) { Guard { check() } }),
    )

    @OptIn(KoreInternalApi::class)
    private fun bindResults(model: Modelo, received: MutableList<Intent>) {
        model.bindKoreIntents(null, { it is Intent }) { received.add(it) }
    }

    private fun iniciarKoin(registry: KoreDestinationRegistry = registro(), bind: (Modelo) -> Unit = {}) {
        startKoin {
            modules(module {
                single { registry }
                viewModel { Modelo(get()).also(bind) }
            })
        }
    }

    private fun registro(onFicha: @Composable (Modelo) -> Unit = {}) = KoreDestinationRegistry(
        listOf(
            destino<Inicio>("inicio") { BasicText("Inicio") },
            destino<Ficha>("ficha", deepLink = "fichas/{id}") { model ->
                onFicha(model)
                val ficha = model.route<Ficha>()
                BasicText("${ficha.id}: ${ficha.titulo}")
            },
            destino<Seccion>("seccion") { BasicText("Sección") },
            destino<Aviso>("aviso", DestinationKind.Dialog) { BasicText("Aviso") },
            destino<Hoja>("hoja", DestinationKind.BottomSheet) { BasicText("Hoja") },
        ),
    )

    private fun registroHosts(onInicio: (Modelo) -> Unit) = KoreDestinationRegistry(
        listOf(
            destino<Inicio>("inicio") { model -> onInicio(model); BasicText("Inicio") },
            destino<Ficha>("ficha") { model -> onInicio(model); BasicText("Ficha") },
            destino<Seccion>("seccion") { BasicText("Sección") },
            destino<PanelInicio>("panel", graph = GrafoPanel) { BasicText("Panel") },
            destino<DetallePanel>("detalle-panel", graph = GrafoPanel) { BasicText("Detalle del panel") },
        ),
    )

    private inline fun <reified R : Any> destino(
        serialName: String,
        kind: DestinationKind = DestinationKind.Screen,
        graph: KoreGraph = Main,
        shell: KClass<out KoreShellKey>? = graph.shell?.let { it::class },
        transition: KClass<out KoreTransitionKey>? = null,
        guards: List<KClass<out KoreGuardKey>> = emptyList(),
        deepLink: String? = null,
        noinline screen: @Composable (Modelo) -> Unit,
    ): KoreDestination = KoreDestination(
        route = R::class,
        name = requireNotNull(R::class.qualifiedName),
        serialName = serialName,
        graph = graph,
        kind = kind,
        description = "",
        viewModel = Modelo::class,
        decode = { KoreNavigationResult.Navigated(Json.decodeFromString<R>(it)) },
        install = { nav, resolved, registry -> koreDestination<R, Modelo>(kind, nav, resolved, registry, screen) },
        shell = shell,
        transition = transition,
        screenGuards = guards,
        deepLink = deepLink,
        routeDescriptor = kotlinx.serialization.serializer<R>().descriptor,
        readRoute = { it.toRoute<R>() },
        encodeRoute = { Json.encodeToJsonElement(kotlinx.serialization.serializer<R>(), it as R).jsonObject },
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
    @Serializable internal data object PanelInicio
    @Serializable internal data object DetallePanel
    private object Panel : KoreHostKey
    private object GrafoPanel : KoreGraph(host = Panel, compactHost = MainHost)
    private object Marco : KoreShellKey
    private object ConMarco : KoreGraph(shell = Marco)
    private object AnimacionGrafo : KoreTransitionKey
    private object AnimacionPantalla : KoreTransitionKey
    private object ConTransicion : KoreGraph(transition = AnimacionGrafo)
    private object Primero { object Sesion : KoreGuardKey }
    private object Segundo { object Sesion : KoreGuardKey }
    private data object Estado : UiState
    @Serializable internal data object Salida
    private object Grafo : KoreGuardKey
    private object Pantalla : KoreGuardKey
    private object Protegido : KoreGraph(guards = listOf(Grafo))
    private sealed interface Intent : UiIntent {
        data object Recibido : Intent
        data object Posterior : Intent
    }
    private class Modelo(handle: SavedStateHandle) : KoreViewModel<Estado, Intent, UiEffect>(handle, { Estado }) {
        @OptIn(KoreInternalApi::class)
        fun volver() {
            navigatorForAction("Modelo", "volver", emptySet(), emptySet()).back()
        }

        @OptIn(KoreInternalApi::class)
        fun abrirAviso() {
            abrir(Aviso)
        }

        @OptIn(KoreInternalApi::class)
        fun abrir(route: Any, restaurarPila: Boolean = false) {
            navigatorForAction(
                "Modelo", "abrir", setOf(Aviso::class, DetallePanel::class, Seccion::class), emptySet(),
            ).navigate(route) { if (restaurarPila) restoreStack() }
        }
    }

    /** Las corrutinas pueden copiar la excepción al recuperar la traza: se compara tipo y mensaje. */
    private fun assertMismoError(esperado: Throwable, actual: Throwable?) {
        assertEquals(esperado::class, actual?.let { it::class })
        assertEquals(esperado.message, actual?.message)
    }
}
