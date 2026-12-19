package com.keltam.kore.navigation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.runComposeUiTest
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.keltam.kore.KoreInternalApi
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class KoreNavigationHistoryTest {
    @AfterTest
    fun cerrarKoin() = cerrarNavegacion()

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
                destino<Inicio>("inicio") {
                    val model = modeloDeEntrada()
                    mainModel = model
                    BasicText("Inicio", Modifier.clickable { model.abrir(DetallePanel) })
                },
                destino<Ficha>("ficha") {
                    val model = modeloDeEntrada()
                    BasicText("Ficha", Modifier.clickable { model.volver() })
                },
                destino<Seccion>(
                    "seccion",
                    guards = listOf(Pantalla::class),
                ) { BasicText("Protegida") },
                destino<Salida>("salida") { BasicText("Salida") },
                destino<PanelInicio>(
                    "panel",
                    graph = GrafoPanel,
                ) { BasicText("Panel") },
                destino<DetallePanel>(
                    "detalle",
                    graph = GrafoPanel,
                ) {
                    val model = modeloDeEntrada()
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
                    KoreNavHost(
                        PanelInicio,
                        panelController,
                        host = Panel,
                    )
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
        assertEquals(
            listOf(
                KoreNavigationCause.Action,
                KoreNavigationCause.Back,
                KoreNavigationCause.Text,
                KoreNavigationCause.SystemBack,
                KoreNavigationCause.GuardRedirect,
            ),
            events.map { it.cause },
        )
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
        assertEquals(
            KoreNavigationCause.DeepLink,
            navigation.history.value
                .single()
                .cause,
        )
        assertEquals(
            "ficha",
            navigation.history.value
                .single()
                .to.type,
        )
        runOnIdle { assertTrue(controller.popBackStack()) }
        onNodeWithText("Inicio").assertIsDisplayed()
    }

    @Test
    fun givenHostWithoutItsStartInStack_whenOpeningLink_thenInsertsStartBelowDestination() = runComposeUiTest {
        val navigation = KoreNavigation()
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Inicio>("inicio") { BasicText("Inicio") },
                destino<Seccion>("seccion") { BasicText("Sección") },
                destino<Ficha>(
                    "ficha",
                    deepLink = "fichas/{id}",
                ) { BasicText("Ficha") },
            ),
        )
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
                destino<Seccion>(
                    "seccion",
                    guards = listOf(Pantalla::class),
                    deepLink = "privado",
                ) { BasicText("Privado") },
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
        assertEquals(
            KoreNavigationCause.DeepLink,
            navigation.history.value
                .single()
                .cause,
        )
        assertEquals(
            "salida",
            navigation.history.value
                .single()
                .to.type,
        )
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
}
