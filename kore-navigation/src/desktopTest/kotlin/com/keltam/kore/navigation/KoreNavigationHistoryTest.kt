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
            destinations = listOf(
                destino<Inicio>(serialName = "inicio") {
                    val model = modeloDeEntrada()
                    mainModel = model
                    BasicText(
                        text = "Inicio",
                        modifier = Modifier.clickable { model.abrir(route = DetallePanel) },
                    )
                },
                destino<Ficha>(serialName = "ficha") {
                    val model = modeloDeEntrada()
                    BasicText(
                        text = "Ficha",
                        modifier = Modifier.clickable { model.volver() },
                    )
                },
                destino<Seccion>(
                    serialName = "seccion",
                    guards = listOf(element = Pantalla::class),
                ) { BasicText(text = "Protegida") },
                destino<Salida>(serialName = "salida") { BasicText(text = "Salida") },
                destino<PanelInicio>(
                    serialName = "panel",
                    graph = GrafoPanel,
                ) { BasicText(text = "Panel") },
                destino<DetallePanel>(
                    serialName = "detalle",
                    graph = GrafoPanel,
                ) {
                    val model = modeloDeEntrada()
                    panelModel = model
                    BasicText(
                        text = "Detalle",
                        modifier = Modifier.clickable { model.volver() },
                    )
                },
            ),
            guards = listOf(
                element = KoreGuardEntry(key = Pantalla::class) { Guard { GuardResult.Redirect(route = Salida) } },
            ),
        )
        iniciarKoin(registry = registry)
        setContent {
            mainController = rememberNavController()
            panelController = rememberNavController()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) {
                Row {
                    KoreNavHost(
                        start = Inicio,
                        navController = mainController,
                    )
                    KoreNavHost(
                        start = PanelInicio,
                        navController = panelController,
                        host = Panel,
                    )
                }
            }
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        onNodeWithText(text = "Panel").assertIsDisplayed()
        assertTrue(actual = navigation.history.value.isEmpty())
        assertSame(
            expected = mainModel,
            actual = navigation.activeScreen(host = MainHost)?.viewModel,
        )

        onNodeWithText(text = "Inicio").performSemanticsAction(key = SemanticsActions.OnClick)
        onNodeWithText(text = "Detalle").assertIsDisplayed()
        assertSame(
            expected = mainModel,
            actual = navigation.activeScreen(host = MainHost)?.viewModel,
        )
        val detail = checkNotNull(value = navigation.activeScreen(host = Panel))
        assertEquals(
            expected = "detalle",
            actual = detail.route.type,
        )
        assertSame(
            expected = panelModel,
            actual = detail.viewModel,
        )

        onNodeWithText(text = "Detalle").performSemanticsAction(key = SemanticsActions.OnClick)
        onNodeWithText(text = "Panel").assertIsDisplayed()
        assertIs<KoreNavigationResult.Navigated>(
            value = navigation.navigate(
                type = "ficha",
                json = """{"id":17}""",
            ),
        )
        onNodeWithText(text = "Ficha").assertIsDisplayed()
        val ficha = checkNotNull(value = navigation.activeScreen(host = MainHost))
        assertEquals(
            expected = JsonPrimitive(value = 17),
            actual = ficha.route.arguments["id"],
        )
        assertNotSame(
            illegal = mainModel,
            actual = ficha.viewModel,
        )

        runOnIdle { assertTrue(actual = mainController.popBackStack()) }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        assertIs<KoreNavigationResult.Navigated>(
            value = navigation.navigate(
                type = "seccion",
                json = "{}",
            ),
        )
        onNodeWithText(text = "Salida").assertIsDisplayed()

        val events = navigation.history.value
        assertEquals(
            expected = listOf(Panel, Panel, MainHost, MainHost, MainHost),
            actual = events.map { it.host },
        )
        assertEquals(
            expected = listOf(
                KoreNavigationCause.Action,
                KoreNavigationCause.Back,
                KoreNavigationCause.Text,
                KoreNavigationCause.SystemBack,
                KoreNavigationCause.GuardRedirect,
            ),
            actual = events.map { it.cause },
        )
        assertEquals(
            expected = listOf("inicio", "detalle", "inicio", "ficha", "inicio"),
            actual = events.map { it.from?.type },
        )
        assertEquals(
            expected = listOf("detalle", "panel", "ficha", "inicio", "salida"),
            actual = events.map { it.to.type },
        )
        assertEquals(
            expected = "Modelo",
            actual = events.first().viewModel,
        )
        assertEquals(
            expected = "abrir",
            actual = events.first().action,
        )
        assertEquals(
            expected = "volver",
            actual = events[1].action,
        )
    }

    @Test
    fun givenLinkBeforeMount_whenMainHostMounts_thenOpensAndRecordsDeepLink() = runComposeUiTest {
        val navigation = KoreNavigation()
        val registry = registro()
        iniciarKoin(registry = registry)
        lateinit var controller: NavHostController
        KoreDeepLinks.open(url = "/fichas/42?titulo=Nota")
        setContent {
            controller = rememberNavController()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) {
                KoreNavHost(
                    start = Inicio,
                    navController = controller,
                )
            }
        }

        onNodeWithText(text = "42: Nota").assertIsDisplayed()
        assertEquals(
            expected = KoreNavigationCause.DeepLink,
            actual = navigation.history.value
                .single()
                .cause,
        )
        assertEquals(
            expected = "ficha",
            actual = navigation.history.value
                .single()
                .to.type,
        )
        runOnIdle { assertTrue(actual = controller.popBackStack()) }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
    }

    @Test
    fun givenHostWithoutItsStartInStack_whenOpeningLink_thenInsertsStartBelowDestination() = runComposeUiTest {
        val navigation = KoreNavigation()
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                destino<Inicio>(serialName = "inicio") { BasicText(text = "Inicio") },
                destino<Seccion>(serialName = "seccion") { BasicText(text = "Sección") },
                destino<Ficha>(
                    serialName = "ficha",
                    deepLink = "fichas/{id}",
                ) { BasicText(text = "Ficha") },
            ),
        )
        iniciarKoin(registry = registry)
        lateinit var controller: NavHostController
        setContent {
            controller = rememberNavController()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) {
                KoreNavHost(
                    start = Inicio,
                    navController = controller,
                )
            }
        }

        onNodeWithText(text = "Inicio").assertIsDisplayed()
        runOnIdle {
            controller.navigate(route = Seccion) { popUpTo(id = controller.graph.id) { inclusive = true } }
            assertEquals(
                expected = null,
                actual = controller.previousBackStackEntry,
            )
        }
        onNodeWithText(text = "Sección").assertIsDisplayed()
        assertEquals(
            expected = KoreNavigationResult.Navigated(route = Ficha(id = 5)),
            actual = navigation.open(url = "fichas/5"),
        )
        onNodeWithText(text = "Ficha").assertIsDisplayed()
        runOnIdle { assertTrue(actual = controller.popBackStack()) }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
    }

    @Test
    fun givenProtectedLink_whenOpening_thenReturnsGuardRedirectAndRecordsDeepLink() = runComposeUiTest {
        val navigation = KoreNavigation()
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                destino<Inicio>(serialName = "inicio") { BasicText(text = "Inicio") },
                destino<Seccion>(
                    serialName = "seccion",
                    guards = listOf(element = Pantalla::class),
                    deepLink = "privado",
                ) { BasicText(text = "Privado") },
                destino<Salida>(serialName = "salida") { BasicText(text = "Salida") },
            ),
            guards = listOf(
                element = KoreGuardEntry(key = Pantalla::class) { Guard { GuardResult.Redirect(route = Salida) } },
            ),
        )
        iniciarKoin(registry = registry)
        setContent {
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) { KoreNavHost(start = Inicio) }
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        assertEquals(
            expected = KoreNavigationResult.UnknownLink,
            actual = navigation.open(url = "/desconocida"),
        )
        assertEquals(
            expected = KoreNavigationResult.Navigated(route = Salida),
            actual = navigation.open(url = "/privado"),
        )
        onNodeWithText(text = "Salida").assertIsDisplayed()
        assertEquals(
            expected = KoreNavigationCause.DeepLink,
            actual = navigation.history.value
                .single()
                .cause,
        )
        assertEquals(
            expected = "salida",
            actual = navigation.history.value
                .single()
                .to.type,
        )
    }

    @Test
    fun givenHost_whenControllerNavigatesDirectly_thenRecordsExternal() = runComposeUiTest {
        val navigation = KoreNavigation()
        val registry = registro()
        iniciarKoin(registry = registry)
        lateinit var controller: NavHostController
        setContent {
            controller = rememberNavController()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) {
                KoreNavHost(
                    start = Inicio,
                    navController = controller,
                )
            }
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()

        runOnIdle { controller.navigate(route = Ficha(id = 7)) }
        onNodeWithText(text = "7: Nueva").assertIsDisplayed()

        val event = navigation.history.value.single()
        assertEquals(
            expected = KoreNavigationCause.External,
            actual = event.cause,
        )
        assertEquals(
            expected = "inicio",
            actual = event.from?.type,
        )
        assertEquals(
            expected = "ficha",
            actual = event.to.type,
        )
        assertEquals(
            expected = JsonPrimitive(value = 7),
            actual = event.to.arguments["id"],
        )
    }

    @Test
    fun givenHostWithPreviousEntry_whenSystemPops_thenRecordsSystemBack() = runComposeUiTest {
        val navigation = KoreNavigation()
        val registry = registro()
        iniciarKoin(registry = registry)
        lateinit var controller: NavHostController
        setContent {
            controller = rememberNavController()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) {
                KoreNavHost(
                    start = Inicio,
                    navController = controller,
                )
            }
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        assertIs<KoreNavigationResult.Navigated>(
            value = navigation.navigate(
                type = "ficha",
                json = """{"id":7}""",
            ),
        )
        onNodeWithText(text = "7: Nueva").assertIsDisplayed()

        runOnIdle { assertTrue(actual = controller.popBackStack()) }
        onNodeWithText(text = "Inicio").assertIsDisplayed()

        val event = navigation.history.value.last()
        assertEquals(
            expected = KoreNavigationCause.SystemBack,
            actual = event.cause,
        )
        assertEquals(
            expected = "ficha",
            actual = event.from?.type,
        )
        assertEquals(
            expected = "inicio",
            actual = event.to.type,
        )
    }

    @Test
    fun givenMoreThanFiftyNavigations_whenReadingHistory_thenReturnsLatestInOrder() = runComposeUiTest {
        val navigation = KoreNavigation()
        val registry = registro()
        iniciarKoin(registry = registry)
        setContent {
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) { KoreNavHost(start = Inicio) }
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()

        repeat(times = 55) { id ->
            assertIs<KoreNavigationResult.Navigated>(
                value = navigation.navigate(
                    type = "ficha",
                    json = """{"id":$id}""",
                ),
            )
        }
        val events = navigation.history.value
        assertEquals(
            expected = (5..54).map { JsonPrimitive(value = it) },
            actual = events.map { it.to.arguments["id"] },
        )
        assertEquals(
            expected = (4..53).map { JsonPrimitive(value = it) },
            actual = events.map { it.from?.arguments?.get(key = "id") },
        )
    }
}
