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
    fun closeKoin() = closeNavigation()

    @Test
    @OptIn(KoreInternalApi::class)
    fun givenSiblingHosts_whenNavigating_thenHistoryAndActiveViewModelsFollowEachHost() = runComposeUiTest {
        val navigation = KoreNavigation()
        lateinit var mainController: NavHostController
        lateinit var panelController: NavHostController
        lateinit var mainModel: Model
        lateinit var panelModel: Model
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                testDestination<Home>(serialName = "home") {
                    val model = entryModel()
                    mainModel = model
                    BasicText(
                        text = "Home",
                        modifier = Modifier.clickable { model.openRoute(route = PanelDetails) },
                    )
                },
                testDestination<RecordRoute>(serialName = "record") {
                    val model = entryModel()
                    BasicText(
                        text = "Record",
                        modifier = Modifier.clickable { model.goBack() },
                    )
                },
                testDestination<Section>(
                    serialName = "section",
                    guards = listOf(element = ScreenGuard::class),
                ) { BasicText(text = "Protected screen") },
                testDestination<Exit>(serialName = "exit") { BasicText(text = "Exit") },
                testDestination<PanelHome>(
                    serialName = "panel",
                    graph = PanelGraph,
                ) { BasicText(text = "Panel") },
                testDestination<PanelDetails>(
                    serialName = "detail",
                    graph = PanelGraph,
                ) {
                    val model = entryModel()
                    panelModel = model
                    BasicText(
                        text = "Details",
                        modifier = Modifier.clickable { model.goBack() },
                    )
                },
            ),
            guards = listOf(
                element = KoreGuardEntry(key = ScreenGuard::class) { Guard { GuardResult.Redirect(route = Exit) } },
            ),
        )
        startTestKoin(registry = registry)
        setContent {
            mainController = rememberNavController()
            panelController = rememberNavController()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) {
                Row {
                    KoreNavHost(
                        start = Home,
                        navController = mainController,
                    )
                    KoreNavHost(
                        start = PanelHome,
                        navController = panelController,
                        host = Panel,
                    )
                }
            }
        }
        onNodeWithText(text = "Home").assertIsDisplayed()
        onNodeWithText(text = "Panel").assertIsDisplayed()
        assertTrue(actual = navigation.history.value.isEmpty())
        assertSame(
            expected = mainModel,
            actual = navigation.activeScreen(host = MainHost)?.viewModel,
        )

        onNodeWithText(text = "Home").performSemanticsAction(key = SemanticsActions.OnClick)
        onNodeWithText(text = "Details").assertIsDisplayed()
        assertSame(
            expected = mainModel,
            actual = navigation.activeScreen(host = MainHost)?.viewModel,
        )
        val detail = checkNotNull(value = navigation.activeScreen(host = Panel))
        assertEquals(
            expected = "detail",
            actual = detail.route.type,
        )
        assertSame(
            expected = panelModel,
            actual = detail.viewModel,
        )

        onNodeWithText(text = "Details").performSemanticsAction(key = SemanticsActions.OnClick)
        onNodeWithText(text = "Panel").assertIsDisplayed()
        assertIs<KoreNavigationResult.Navigated>(
            value = navigation.navigate(
                type = "record",
                json = """{"id":17}""",
            ),
        )
        onNodeWithText(text = "Record").assertIsDisplayed()
        val record = checkNotNull(value = navigation.activeScreen(host = MainHost))
        assertEquals(
            expected = JsonPrimitive(value = 17),
            actual = record.route.arguments["id"],
        )
        assertNotSame(
            illegal = mainModel,
            actual = record.viewModel,
        )

        runOnIdle { assertTrue(actual = mainController.popBackStack()) }
        onNodeWithText(text = "Home").assertIsDisplayed()
        assertIs<KoreNavigationResult.Navigated>(
            value = navigation.navigate(
                type = "section",
                json = "{}",
            ),
        )
        onNodeWithText(text = "Exit").assertIsDisplayed()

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
            expected = listOf("home", "detail", "home", "record", "home"),
            actual = events.map { it.from?.type },
        )
        assertEquals(
            expected = listOf("detail", "panel", "record", "home", "exit"),
            actual = events.map { it.to.type },
        )
        assertEquals(
            expected = "Model",
            actual = events.first().viewModel,
        )
        assertEquals(
            expected = "openRoute",
            actual = events.first().action,
        )
        assertEquals(
            expected = "goBack",
            actual = events[1].action,
        )
    }

    @Test
    fun givenLinkBeforeMount_whenMainHostMounts_thenOpensAndRecordsDeepLink() = runComposeUiTest {
        val navigation = KoreNavigation()
        val registry = testRegistry()
        startTestKoin(registry = registry)
        lateinit var controller: NavHostController
        KoreDeepLinks.open(url = "/records/42?titulo=Note")
        setContent {
            controller = rememberNavController()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) {
                KoreNavHost(
                    start = Home,
                    navController = controller,
                )
            }
        }

        onNodeWithText(text = "42: Note").assertIsDisplayed()
        assertEquals(
            expected = KoreNavigationCause.DeepLink,
            actual = navigation.history.value
                .single()
                .cause,
        )
        assertEquals(
            expected = "record",
            actual = navigation.history.value
                .single()
                .to.type,
        )
        runOnIdle { assertTrue(actual = controller.popBackStack()) }
        onNodeWithText(text = "Home").assertIsDisplayed()
    }

    @Test
    fun givenHostWithoutItsStartInStack_whenOpeningLink_thenInsertsStartBelowDestination() = runComposeUiTest {
        val navigation = KoreNavigation()
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                testDestination<Home>(serialName = "home") { BasicText(text = "Home") },
                testDestination<Section>(serialName = "section") { BasicText(text = "Section") },
                testDestination<RecordRoute>(
                    serialName = "record",
                    deepLink = "records/{id}",
                ) { BasicText(text = "Record") },
            ),
        )
        startTestKoin(registry = registry)
        lateinit var controller: NavHostController
        setContent {
            controller = rememberNavController()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) {
                KoreNavHost(
                    start = Home,
                    navController = controller,
                )
            }
        }

        onNodeWithText(text = "Home").assertIsDisplayed()
        runOnIdle {
            controller.navigate(route = Section) { popUpTo(id = controller.graph.id) { inclusive = true } }
            assertEquals(
                expected = null,
                actual = controller.previousBackStackEntry,
            )
        }
        onNodeWithText(text = "Section").assertIsDisplayed()
        assertEquals(
            expected = KoreNavigationResult.Navigated(route = RecordRoute(id = 5)),
            actual = navigation.open(url = "records/5"),
        )
        onNodeWithText(text = "Record").assertIsDisplayed()
        runOnIdle { assertTrue(actual = controller.popBackStack()) }
        onNodeWithText(text = "Home").assertIsDisplayed()
    }

    @Test
    fun givenProtectedLink_whenOpening_thenReturnsGuardRedirectAndRecordsDeepLink() = runComposeUiTest {
        val navigation = KoreNavigation()
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                testDestination<Home>(serialName = "home") { BasicText(text = "Home") },
                testDestination<Section>(
                    serialName = "section",
                    guards = listOf(element = ScreenGuard::class),
                    deepLink = "private",
                ) { BasicText(text = "Private") },
                testDestination<Exit>(serialName = "exit") { BasicText(text = "Exit") },
            ),
            guards = listOf(
                element = KoreGuardEntry(key = ScreenGuard::class) { Guard { GuardResult.Redirect(route = Exit) } },
            ),
        )
        startTestKoin(registry = registry)
        setContent {
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) { KoreNavHost(start = Home) }
        }
        onNodeWithText(text = "Home").assertIsDisplayed()
        assertEquals(
            expected = KoreNavigationResult.UnknownLink,
            actual = navigation.open(url = "/unknown"),
        )
        assertEquals(
            expected = KoreNavigationResult.Navigated(route = Exit),
            actual = navigation.open(url = "/private"),
        )
        onNodeWithText(text = "Exit").assertIsDisplayed()
        assertEquals(
            expected = KoreNavigationCause.DeepLink,
            actual = navigation.history.value
                .single()
                .cause,
        )
        assertEquals(
            expected = "exit",
            actual = navigation.history.value
                .single()
                .to.type,
        )
    }

    @Test
    fun givenHost_whenControllerNavigatesDirectly_thenRecordsExternal() = runComposeUiTest {
        val navigation = KoreNavigation()
        val registry = testRegistry()
        startTestKoin(registry = registry)
        lateinit var controller: NavHostController
        setContent {
            controller = rememberNavController()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) {
                KoreNavHost(
                    start = Home,
                    navController = controller,
                )
            }
        }
        onNodeWithText(text = "Home").assertIsDisplayed()

        runOnIdle { controller.navigate(route = RecordRoute(id = 7)) }
        onNodeWithText(text = "7: New").assertIsDisplayed()

        val event = navigation.history.value.single()
        assertEquals(
            expected = KoreNavigationCause.External,
            actual = event.cause,
        )
        assertEquals(
            expected = "home",
            actual = event.from?.type,
        )
        assertEquals(
            expected = "record",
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
        val registry = testRegistry()
        startTestKoin(registry = registry)
        lateinit var controller: NavHostController
        setContent {
            controller = rememberNavController()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) {
                KoreNavHost(
                    start = Home,
                    navController = controller,
                )
            }
        }
        onNodeWithText(text = "Home").assertIsDisplayed()
        assertIs<KoreNavigationResult.Navigated>(
            value = navigation.navigate(
                type = "record",
                json = """{"id":7}""",
            ),
        )
        onNodeWithText(text = "7: New").assertIsDisplayed()

        runOnIdle { assertTrue(actual = controller.popBackStack()) }
        onNodeWithText(text = "Home").assertIsDisplayed()

        val event = navigation.history.value.last()
        assertEquals(
            expected = KoreNavigationCause.SystemBack,
            actual = event.cause,
        )
        assertEquals(
            expected = "record",
            actual = event.from?.type,
        )
        assertEquals(
            expected = "home",
            actual = event.to.type,
        )
    }

    @Test
    fun givenMoreThanFiftyNavigations_whenReadingHistory_thenReturnsLatestInOrder() = runComposeUiTest {
        val navigation = KoreNavigation()
        val registry = testRegistry()
        startTestKoin(registry = registry)
        setContent {
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) { KoreNavHost(start = Home) }
        }
        onNodeWithText(text = "Home").assertIsDisplayed()

        repeat(times = 55) { id ->
            assertIs<KoreNavigationResult.Navigated>(
                value = navigation.navigate(
                    type = "record",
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
