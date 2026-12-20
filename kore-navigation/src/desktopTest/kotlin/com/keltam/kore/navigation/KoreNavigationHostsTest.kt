package com.keltam.kore.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.lifecycle.ViewModel
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.DialogNavigator
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.keltam.kore.DestinationKind
import com.keltam.kore.UncaughtIntentErrors
import com.keltam.kore.compose.OnNavigation
import com.keltam.kore.compose.Stateful
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.Serializable
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.context.loadKoinModules
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class KoreNavigationHostsTest {
    @AfterTest
    fun closeKoin() = closeNavigation()

    private class PanelViewModel : ViewModel()

    @Test
    fun givenNestedNavHost_whenRequestingSameAndDifferentTypes_thenUsesItsOwnEntry() = runComposeUiTest {
        val models = mutableListOf<Model>()
        val registry = testRegistry {
            // The NavHost receives the parent's local but has its own ViewModelStoreOwner.
            NavHost(
                navController = rememberNavController(),
                startDestination = Home,
            ) {
                composable<Home> {
                    Stateful<Model> { BasicText(text = "Nested model") }
                    Stateful<PanelViewModel> { BasicText(text = "Nested panel") }
                }
            }
        }
        startTestKoin(registry = registry) { models.add(element = it) }
        loadKoinModules(module = module { viewModel { PanelViewModel() } })
        setContent { KoreNavHost(start = RecordRoute(id = 1)) }

        onNodeWithText(text = "Nested model").assertExists()
        onNodeWithText(text = "Nested panel").assertExists()
        runOnIdle {
            assertEquals(
                expected = 2,
                actual = models.size,
            )
            assertNotSame(
                illegal = models[0],
                actual = models[1],
            )
        }
    }

    @Test
    fun givenHost_whenOpeningRoutes_thenViewModelReadsArgumentsAndDefaults() = runComposeUiTest {
        startTestKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Home,
                navController = nav,
            )
        }
        onNodeWithText(text = "Home").assertIsDisplayed()
        runOnIdle { nav.apply(command = openRoute(route = RecordRoute(id = 7))) }
        onNodeWithText(text = "7: New").assertIsDisplayed()
        runOnIdle {
            nav.apply(
                command = openRoute(
                    route = RecordRoute(
                        id = 11,
                        title = "Saved",
                    ),
                ),
            )
        }
        onNodeWithText(text = "11: Saved").assertIsDisplayed()
        runOnIdle {
            nav.apply(
                command = NavCommand.Back(
                    viewModel = "Model",
                    action = "close",
                    result = null,
                ),
            )
        }
        onNodeWithText(text = "7: New").assertIsDisplayed()
    }

    @Test
    fun givenSingleTop_whenArgumentsChange_thenReplacesViewModelAndKeepsStack() = runComposeUiTest {
        lateinit var model: Model
        startTestKoin(registry = testRegistry(onRecord = { model = it }))
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Home,
                navController = nav,
            )
        }
        runOnIdle { nav.apply(command = openRoute(route = RecordRoute(id = 0))) }
        onNodeWithText(text = "0: New").assertIsDisplayed()
        runOnIdle { nav.apply(command = openRoute(route = RecordRoute(id = 1))) }
        onNodeWithText(text = "1: New").assertIsDisplayed()
        val previous = runOnIdle { model }
        val previousEntry = runOnIdle { nav.previousBackStackEntry }
        runOnIdle {
            nav.apply(
                command = openRoute(
                    route = RecordRoute(id = 1),
                    options = NavOptions(singleTop = true),
                ),
            )
        }
        runOnIdle {
            assertSame(
                expected = previous,
                actual = model,
            )
        }
        runOnIdle {
            nav.apply(
                command = openRoute(
                    route = RecordRoute(id = 2),
                    options = NavOptions(singleTop = true),
                ),
            )
        }
        onNodeWithText(text = "2: New").assertIsDisplayed()
        runOnIdle {
            assertNotSame(
                illegal = previous,
                actual = model,
            )
            assertSame(
                expected = previousEntry,
                actual = nav.previousBackStackEntry,
            )
            nav.apply(
                command = NavCommand.Back(
                    viewModel = "Model",
                    action = "close",
                    result = null,
                ),
            )
        }
        onNodeWithText(text = "0: New").assertIsDisplayed()
    }

    @Test
    fun givenGeneratedDestination_whenViewModelNavigates_thenConsumesCommand() = runComposeUiTest {
        lateinit var model: Model
        startTestKoin(registry = testRegistry(onRecord = { model = it }))
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Home,
                navController = nav,
            )
        }
        runOnIdle { nav.apply(command = openRoute(route = RecordRoute(id = 1))) }
        onNodeWithText(text = "1: New").assertIsDisplayed()
        runOnIdle { model.openNotice() }
        onNodeWithText(text = "Notice").assertIsDisplayed()
    }

    @Test
    fun givenGeneratedDestination_whenInstallingOnNavigation_thenRejectsSecondConsumer() {
        startTestKoin(registry = testRegistry(onRecord = { it.OnNavigation {} }))
        val error = assertFailsWith<IllegalStateException> {
            runComposeUiTest {
                setContent { KoreNavHost(start = RecordRoute(id = 1)) }
                waitForIdle()
            }
        }
        assertEquals(
            expected = "KoreNavHost already handles navigation for this view model",
            actual = error.message,
        )
    }

    @Test
    fun givenStandaloneViewModel_whenUsingOnNavigation_thenConsumesCommands() = runComposeUiTest {
        val model = Model(handle = SavedStateHandle())
        val commands = mutableListOf<NavCommand>()
        setContent { model.OnNavigation { commands.add(element = it) } }
        runOnIdle { model.openNotice() }
        runOnIdle {
            assertEquals(
                expected = openRoute(route = Notice),
                actual = commands.single(),
            )
        }
    }

    @Test
    fun givenInitialEntry_whenGoingBack_thenKeepsStart() = runComposeUiTest {
        startTestKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Home,
                navController = nav,
            )
        }
        runOnIdle {
            nav.apply(
                command = NavCommand.Back(
                    viewModel = "Model",
                    action = "close",
                    result = null,
                ),
            )
        }
        onNodeWithText(text = "Home").assertIsDisplayed()
        runOnIdle { assertNull(actual = nav.previousBackStackEntry) }
    }

    @Test
    fun givenSheet_whenTappingInsideAndOutside_thenOnlyOutsideDismisses() = runComposeUiTest {
        startTestKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Home,
                navController = nav,
            )
        }
        runOnIdle { nav.apply(command = openRoute(route = Sheet)) }
        val sheet = onNodeWithText(text = "Sheet")
        runOnUiThread { sheet.performTouchInput { click() } }
        sheet.assertIsDisplayed()
        runOnUiThread {
            sheet.performTouchInput {
                click(
                    position = Offset(
                        x = center.x,
                        y = -20f,
                    ),
                )
            }
        }
        onNodeWithText(text = "Home").assertIsDisplayed()
        runOnIdle { assertTrue(actual = nav.currentDestination?.hasRoute<Home>() == true) }
    }

    @Test
    fun givenCustomHost_whenMixingRegisteredAndManualDestinations_thenOpensDialogAndSheet() = runComposeUiTest {
        startTestKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            NavHost(
                navController = nav,
                startDestination = Home,
            ) {
                koreDestinations(
                    graph = Main,
                    navController = nav,
                )
                composable<Manual> { BasicText(text = "Manual") }
            }
        }
        runOnIdle { nav.apply(command = openRoute(route = Manual)) }
        onNodeWithText(text = "Manual").assertIsDisplayed()
        runOnIdle { nav.apply(command = openRoute(route = Notice)) }
        onNodeWithText(text = "Notice").assertIsDisplayed()
        runOnIdle { assertIs<DialogNavigator.Destination>(value = nav.currentDestination) }
        runOnIdle {
            nav.apply(
                command = NavCommand.Back(
                    viewModel = "Model",
                    action = "close",
                    result = null,
                ),
            )
        }
        onNodeWithText(text = "Manual").assertIsDisplayed()
        runOnIdle { nav.apply(command = openRoute(route = Sheet)) }
        onNodeWithText(text = "Sheet").assertIsDisplayed()
        runOnIdle { assertIs<DialogNavigator.Destination>(value = nav.currentDestination) }
    }

    @Test
    fun givenStack_whenApplyingNavigationOptionsAndBackCommands_thenUpdatesEntries() = runComposeUiTest {
        startTestKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Home,
                navController = nav,
            )
        }
        runOnIdle {
            nav.apply(command = openRoute(route = RecordRoute(id = 1)))
            nav.apply(
                command = openRoute(
                    route = RecordRoute(id = 2),
                    options = NavOptions(singleTop = true),
                ),
            )
            assertEquals(
                expected = RecordRoute(id = 2),
                actual = nav.currentBackStackEntry?.toRoute<RecordRoute>(),
            )
            assertTrue(actual = nav.previousBackStackEntry?.destination?.hasRoute<Home>() == true)

            nav.apply(command = openRoute(route = Section))
            nav.apply(
                command = openRoute(
                    route = RecordRoute(id = 3),
                    options = NavOptions(
                        popUpTo = NavOptions.PopUpTo(
                            route = RecordRoute::class,
                            inclusive = true,
                        ),
                    ),
                ),
            )
            assertTrue(actual = nav.previousBackStackEntry?.destination?.hasRoute<Home>() == true)
            nav.apply(
                command = NavCommand.BackTo(
                    viewModel = "Model",
                    action = "goBack",
                    route = Home::class,
                    inclusive = false,
                ),
            )
            assertTrue(actual = nav.currentDestination?.hasRoute<Home>() == true)

            nav.apply(command = openRoute(route = Section))
            nav.apply(command = openRoute(route = RecordRoute(id = 4)))
            nav.apply(
                command = NavCommand.BackTo(
                    viewModel = "Model",
                    action = "goBack",
                    route = Section::class,
                    inclusive = true,
                ),
            )
            assertTrue(actual = nav.currentDestination?.hasRoute<Home>() == true)
            nav.apply(command = openRoute(route = Section))
            nav.apply(
                command = NavCommand.ReplaceAll(
                    viewModel = "Model",
                    action = "replace",
                    route = RecordRoute(id = 5),
                ),
            )
            assertEquals(
                expected = RecordRoute(id = 5),
                actual = nav.currentBackStackEntry?.toRoute<RecordRoute>(),
            )
            assertNull(actual = nav.previousBackStackEntry)
        }
    }

    @Test
    fun givenMenuEntries_whenRestoringStacks_thenKeepsBothStacks() = runComposeUiTest {
        startTestKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Home,
                navController = nav,
            )
        }
        runOnIdle {
            val restore = NavOptions(restoreStack = true)
            nav.apply(command = openRoute(route = RecordRoute(id = 3)))
            nav.apply(
                command = openRoute(
                    route = Section,
                    options = restore,
                ),
            )
            assertTrue(actual = nav.currentDestination?.hasRoute<Section>() == true)
            nav.apply(command = openRoute(route = RecordRoute(id = 9)))
            nav.apply(
                command = openRoute(
                    route = Home,
                    options = restore,
                ),
            )
            assertEquals(
                expected = RecordRoute(id = 3),
                actual = nav.currentBackStackEntry?.toRoute<RecordRoute>(),
            )
            assertTrue(actual = nav.previousBackStackEntry?.destination?.hasRoute<Home>() == true)
            nav.apply(
                command = openRoute(
                    route = Section,
                    options = restore,
                ),
            )
            assertEquals(
                expected = RecordRoute(id = 9),
                actual = nav.currentBackStackEntry?.toRoute<RecordRoute>(),
            )
            assertTrue(actual = nav.previousBackStackEntry?.destination?.hasRoute<Section>() == true)
            nav.apply(
                command = NavCommand.Back(
                    viewModel = "Model",
                    action = "goBack",
                    result = null,
                ),
            )
            assertTrue(actual = nav.currentDestination?.hasRoute<Section>() == true)
            nav.apply(
                command = NavCommand.Back(
                    viewModel = "Model",
                    action = "goBack",
                    result = null,
                ),
            )
            assertTrue(actual = nav.currentDestination?.hasRoute<Home>() == true)
        }
    }

    @Test
    fun givenTwoHosts_whenNavigatorSendsCommand_thenRouteGraphSelectsHost() = runComposeUiTest {
        lateinit var model: Model
        lateinit var main: NavHostController
        lateinit var panel: NavHostController
        startTestKoin(registry = hostRegistry { model = it })
        setContent {
            main = rememberNavController()
            panel = rememberNavController()
            KoreNavigationScope {
                Row {
                    KoreNavHost(
                        start = Home,
                        navController = main,
                    )
                    KoreNavHost(
                        host = Panel,
                        start = PanelHome,
                        navController = panel,
                    )
                }
            }
        }
        runOnIdle { model.openRoute(route = PanelDetails) }
        onNodeWithText(text = "Panel details").assertIsDisplayed()
        runOnIdle {
            assertTrue(actual = main.currentDestination?.hasRoute<Home>() == true)
            assertTrue(actual = panel.currentDestination?.hasRoute<PanelDetails>() == true)
        }
    }

    @Test
    fun givenCompactLayout_whenOpeningPanelRoute_thenUsesMainHost() = runComposeUiTest {
        lateinit var model: Model
        startTestKoin(registry = hostRegistry { model = it })
        setContent {
            CompositionLocalProvider(value = LocalKoreCompact provides true) { KoreNavHost(start = Home) }
        }
        runOnIdle { model.openRoute(route = PanelDetails) }
        onNodeWithText(text = "Panel details").assertIsDisplayed()
    }

    @Test
    fun givenTwoStacks_whenSwitchingToCompact_thenKeepsStacksAndRoutesNextCommandToMain() = runComposeUiTest {
        val compact = mutableStateOf(value = false)
        lateinit var main: NavHostController
        lateinit var panel: NavHostController
        lateinit var model: Model
        startTestKoin(registry = hostRegistry { model = it })
        setContent {
            main = rememberNavController()
            panel = rememberNavController()
            CompositionLocalProvider(value = LocalKoreCompact provides compact.value) {
                KoreNavigationScope {
                    Row {
                        KoreNavHost(
                            start = Home,
                            navController = main,
                        )
                        KoreNavHost(
                            start = PanelHome,
                            navController = panel,
                            host = Panel,
                        )
                    }
                }
            }
        }
        runOnIdle { main.apply(command = openRoute(route = RecordRoute(id = 3))) }
        val record = runOnIdle { main.currentBackStackEntry }
        val home = runOnIdle { main.previousBackStackEntry }
        val panelHome = runOnIdle { panel.currentBackStackEntry }
        runOnIdle { compact.value = true }
        runOnIdle {
            assertEquals(
                expected = RecordRoute(id = 3),
                actual = main.currentBackStackEntry?.toRoute<RecordRoute>(),
            )
            assertSame(
                expected = record,
                actual = main.currentBackStackEntry,
            )
            assertSame(
                expected = home,
                actual = main.previousBackStackEntry,
            )
            assertSame(
                expected = panelHome,
                actual = panel.currentBackStackEntry,
            )
            model.openRoute(route = PanelDetails)
        }
        onNodeWithText(text = "Panel details").assertIsDisplayed()
        runOnIdle {
            assertSame(
                expected = record,
                actual = main.previousBackStackEntry,
            )
            assertSame(
                expected = panelHome,
                actual = panel.currentBackStackEntry,
            )
        }
    }

    @Test
    fun givenTwoMainHosts_whenViewModelNavigates_thenOnlyItsHostChanges() = runComposeUiTest {
        lateinit var first: NavHostController
        lateinit var second: NavHostController
        lateinit var model: Model
        startTestKoin(
            registry = testRegistry(onRecord = {
                if (it.route<RecordRoute>().id == 1) {
                    model = it
                }
            }),
        )
        setContent {
            first = rememberNavController()
            second = rememberNavController()
            Row {
                KoreNavHost(
                    start = RecordRoute(id = 1),
                    navController = first,
                )
                KoreNavHost(
                    start = RecordRoute(id = 2),
                    navController = second,
                )
            }
        }
        onNodeWithText(text = "1: New").assertIsDisplayed()
        runOnIdle { model.openRoute(route = Section) }
        onNodeWithText(text = "Section").assertIsDisplayed()
        runOnIdle {
            assertEquals(
                expected = RecordRoute(id = 2),
                actual = second.currentBackStackEntry?.toRoute<RecordRoute>(),
            )
        }
    }

    @Test
    fun givenInitialLinkToSibling_whenItsStartGuardSuspends_thenDeliversAfterMount() = runComposeUiTest {
        val checkingStart = CompletableDeferred<Unit>()
        val allowStart = CompletableDeferred<Unit>()
        val deepLinks = KoreDeepLinkQueue { "/panel-details" }
        val navigation = KoreNavigation()
        var historyBound = false
        lateinit var panel: NavHostController
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                testDestination<Home>(
                    serialName = "home",
                    deepLink = "home",
                ) { BasicText(text = "Home") },
                testDestination<PanelHome>(
                    serialName = "panel",
                    graph = PanelGraph,
                    guards = listOf(element = ScreenGuard::class),
                ) {
                    BasicText(text = "Panel home")
                },
                testDestination<PanelDetails>(
                    serialName = "panel-details",
                    graph = PanelGraph,
                    deepLink = "panel-details",
                ) {
                    BasicText(text = "Panel details")
                },
            ),
            guards = listOf(
                element = KoreGuardEntry(key = ScreenGuard::class) {
                    Guard {
                        checkingStart.complete(value = Unit)
                        allowStart.await()
                        GuardResult.Allow
                    }
                },
            ),
        )
        startTestKoin(registry = registry)
        setContent {
            CompositionLocalProvider(
                LocalKoreBrowserHistoryBinder provides { _, _ -> historyBound = true },
                LocalKoreDeepLinkQueue provides deepLinks,
            ) {
                KoreNavigationScope(
                    registry = registry,
                    navigation = navigation,
                ) {
                    Row {
                        KoreNavHost(start = Home)
                        panel = rememberNavController()
                        KoreNavHost(
                            start = PanelHome,
                            navController = panel,
                            host = Panel,
                        )
                    }
                }
            }
        }

        waitUntil { checkingStart.isCompleted }
        onNodeWithText(text = "Home").assertIsDisplayed()
        onNodeWithText(text = "Panel details").assertDoesNotExist()
        runOnIdle {
            assertTrue(actual = historyBound)
            allowStart.complete(value = Unit)
        }

        waitUntil { navigation.history.value.any { it.cause == KoreNavigationCause.DeepLink } }
        onNodeWithText(text = "Panel details").assertIsDisplayed()
        runOnIdle {
            assertEquals(
                expected = PanelDetails,
                actual = panel.currentBackStackEntry?.toRoute<PanelDetails>(),
            )
            assertEquals(
                expected = PanelHome,
                actual = panel.previousBackStackEntry?.toRoute<PanelHome>(),
            )
            assertEquals(
                expected = Panel,
                actual = navigation.history.value
                    .single { it.cause == KoreNavigationCause.DeepLink }
                    .host,
            )
            assertTrue(actual = historyBound)
        }
    }

    @Test
    fun givenMissingHost_whenInitialLinkWaits_thenProcessesOtherLinksAndRetriesAfterUnmount() = runComposeUiTest {
        val mounted = mutableStateOf(value = true)
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        var bindings = 0
        var urlReads = 0
        val deepLinks = KoreDeepLinkQueue {
            urlReads++
            "/panel-details"
        }
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                testDestination<Home>(serialName = "home") { BasicText(text = "Home") },
                testDestination<Exit>(
                    serialName = "exit",
                    deepLink = "exit",
                ) { BasicText(text = "Exit") },
                testDestination<PanelDetails>(
                    serialName = "panel-details",
                    graph = PanelGraph,
                    deepLink = "panel-details",
                ) {},
            ),
        )
        startTestKoin(registry = registry)
        val bindHistory: suspend (NavController, KoreHostRouter) -> Unit = { _, _ -> bindings++ }
        setContent {
            CompositionLocalProvider(
                LocalKoreBrowserHistoryBinder provides bindHistory,
                LocalKoreDeepLinkQueue provides deepLinks,
            ) {
                if (mounted.value) {
                    KoreNavHost(
                        start = Home,
                        registry = registry,
                    )
                }
            }
        }

        onNodeWithText(text = "Home").assertIsDisplayed()
        runOnIdle {
            assertEquals(
                expected = 1,
                actual = bindings,
            )
            assertEquals(
                expected = 1,
                actual = urlReads,
            )
            deepLinks.open(url = "/exit")
        }
        onNodeWithText(text = "Exit").assertIsDisplayed()
        runOnIdle {
            assertTrue(actual = errors.isEmpty())
            mounted.value = false
        }
        onNodeWithText(text = "Exit").assertDoesNotExist()

        runOnIdle { mounted.value = true }
        onNodeWithText(text = "Home").assertIsDisplayed()
        waitUntil(timeoutMillis = DEEP_LINK_HOST_TIMEOUT_MS + 3_000) { errors.isNotEmpty() }
        runOnIdle {
            assertEquals(
                expected = 2,
                actual = bindings,
            )
            assertEquals(
                expected = 1,
                actual = urlReads,
            )
            assertTrue(
                actual = errors
                    .single()
                    .message
                    .orEmpty()
                    .contains(other = "was not mounted"),
            )
        }
    }

    @Test
    fun givenNestedHosts_whenMountingAgain_thenOnlyOuterHostUsesBrowserHistory() = runComposeUiTest {
        val mounted = mutableStateOf(value = true)
        var initialUrl = "/records/42?titulo=Note"
        var urlReads = 0
        val deepLinks = KoreDeepLinkQueue {
            urlReads++
            initialUrl
        }
        val bound = mutableListOf<NavController>()
        val bindHistory: suspend (NavController, KoreHostRouter) -> Unit = { controller, _ ->
            bound.add(element = controller)
        }
        lateinit var outer: NavHostController
        lateinit var inner: NavHostController
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                testDestination<Home>(serialName = "home") { BasicText(text = "Home") },
                testDestination<RecordRoute>(
                    serialName = "record",
                    deepLink = "records/{id}",
                ) {
                    inner = rememberNavController()
                    KoreNavHost(
                        start = Section,
                        navController = inner,
                    )
                },
                testDestination<Section>(serialName = "section") { BasicText(text = "Nested host") },
                testDestination<Exit>(serialName = "exit") { BasicText(text = "Nested exit") },
            ),
        )
        startTestKoin(registry = registry)
        setContent {
            CompositionLocalProvider(
                LocalKoreBrowserHistoryBinder provides bindHistory,
                LocalKoreDeepLinkQueue provides deepLinks,
            ) {
                if (mounted.value) {
                    outer = rememberNavController()
                    KoreNavHost(
                        start = Home,
                        navController = outer,
                        registry = registry,
                    )
                }
            }
        }

        onNodeWithText(text = "Nested host").assertIsDisplayed()
        val firstOuter = runOnIdle {
            assertEquals(
                expected = RecordRoute(
                    id = 42,
                    title = "Note",
                ),
                actual = outer.currentBackStackEntry?.toRoute<RecordRoute>(),
            )
            assertEquals(
                expected = Home,
                actual = outer.previousBackStackEntry?.toRoute<Home>(),
            )
            assertEquals(
                expected = listOf<NavController>(element = outer),
                actual = bound,
            )
            assertEquals(
                expected = 1,
                actual = urlReads,
            )
            inner.navigate(route = Exit)
            outer
        }
        onNodeWithText(text = "Nested exit").assertIsDisplayed()
        runOnIdle {
            assertEquals(
                expected = RecordRoute(
                    id = 42,
                    title = "Note",
                ),
                actual = firstOuter.currentBackStackEntry?.toRoute<RecordRoute>(),
            )
            assertEquals(
                expected = listOf<NavController>(element = firstOuter),
                actual = bound,
            )
            mounted.value = false
        }
        onNodeWithText(text = "Nested exit").assertDoesNotExist()

        runOnIdle {
            initialUrl = "/records/8"
            mounted.value = true
        }
        onNodeWithText(text = "Home").assertIsDisplayed()
        runOnIdle {
            assertNotSame(
                illegal = firstOuter,
                actual = outer,
            )
            assertEquals(
                expected = Home,
                actual = outer.currentBackStackEntry?.toRoute<Home>(),
            )
            assertEquals(
                expected = listOf<NavController>(firstOuter, outer),
                actual = bound,
            )
            assertEquals(
                expected = 1,
                actual = urlReads,
            )
        }
    }

    @Test
    fun givenInvalidCommand_whenControllerFails_thenRouterReportsError() = runComposeUiTest {
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        val registry = hostRegistry {}
        startTestKoin(registry = registry)
        lateinit var nav: NavHostController
        lateinit var router: KoreHostRouter
        setContent {
            nav = rememberNavController()
            val scope = rememberCoroutineScope()
            router =
                remember(
                    key1 = registry,
                    key2 = scope,
                ) {
                    KoreHostRouter(
                        registry = registry,
                        scope = scope,
                    ) { false }
                }
            KoreNavHost(
                start = Home,
                navController = nav,
            )
        }
        lateinit var unmount: () -> Unit
        runOnIdle {
            unmount = router.mount(
                host = MainHost,
                controller = nav,
            )
            router.dispatch(
                source = nav,
                command = openRoute(route = Manual),
            )
        }
        waitUntil { errors.isNotEmpty() }
        runOnIdle {
            assertIs<IllegalArgumentException>(value = errors.single())
            unmount()
        }
    }

    @Test
    fun givenMissingHost_whenNavigating_thenReportsErrorAndAcceptsNextCommand() = runComposeUiTest {
        lateinit var model: Model
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        startTestKoin(registry = hostRegistry { model = it })
        setContent { KoreNavHost(start = Home) }
        runOnIdle { model.openRoute(route = PanelDetails) }
        runOnIdle {
            assertTrue(
                actual = errors
                    .single()
                    .message
                    .orEmpty()
                    .contains(other = "is not mounted"),
            )
            model.openRoute(route = Section)
        }
        onNodeWithText(text = "Section").assertIsDisplayed()
    }

    @Test
    fun givenStartOnAnotherHost_whenMounting_thenRejectsStart() {
        startTestKoin(registry = hostRegistry {})
        val error = assertFailsWith<IllegalArgumentException> {
            runComposeUiTest {
                setContent {
                    KoreNavHost(
                        start = Home,
                        host = Panel,
                    )
                }
                waitForIdle()
            }
        }
        assertTrue(actual = error.message.orEmpty().contains(other = "does not belong to host"))
    }

    @Test
    fun givenShellViewModel_whenChangingMenuEntry_thenRestoresStack() = runComposeUiTest {
        startTestKoin(
            registry = KoreDestinationRegistry(
                destinations = listOf(
                    testDestination<Home>(
                        serialName = "home",
                        graph = WithFrame,
                    ) { BasicText(text = "Home") },
                    testDestination<Section>(
                        serialName = "section",
                        graph = WithFrame,
                    ) { BasicText(text = "Section") },
                ),
                shells = listOf(
                    element = KoreShellEntry(key = Frame::class) { content ->
                        val menu = koinViewModel<Model>()
                        menu.NavigateWithKore()
                        Row {
                            BasicText(
                                text = "Open section",
                                modifier = Modifier.clickable {
                                    menu.openRoute(
                                        route = Section,
                                        restoreBackStack = true,
                                    )
                                },
                            )
                            content()
                        }
                    },
                ),
            ),
        )
        setContent { KoreNavHost(start = Home) }

        onNodeWithText(text = "Home").assertIsDisplayed()
        // Run onClick on the UI thread with the unconfined dispatcher from runComposeUiTest.
        onNodeWithText(text = "Open section").performSemanticsAction(key = SemanticsActions.OnClick)
        onNodeWithText(text = "Section").assertIsDisplayed()
        onNodeWithText(text = "Home").assertDoesNotExist()
    }

    @Test
    fun givenCustomHost_whenNavigating_thenReusesShellUntilNoShell() = runComposeUiTest {
        lateinit var nav: NavHostController
        var shells = 0
        var hosts = 0
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                testDestination<Home>(
                    serialName = "home",
                    graph = WithFrame,
                ) { BasicText(text = "Home") },
                testDestination<Section>(
                    serialName = "section",
                    graph = WithFrame,
                ) { BasicText(text = "Section") },
                testDestination<Manual>(
                    serialName = "outside",
                    graph = WithFrame,
                    shell = null,
                ) { BasicText(text = "Outside") },
            ),
            shells = listOf(
                element = KoreShellEntry(key = Frame::class) { content ->
                    val instance = remember { ++shells }
                    Row {
                        BasicText(text = "Shell $instance")
                        content()
                    }
                },
            ),
        )
        startTestKoin(registry = registry)
        setContent {
            nav = rememberNavController()
            KoreShellHost(navController = nav) {
                val instance = remember { ++hosts }
                BasicText(text = "Host $instance")
                NavHost(
                    navController = nav,
                    startDestination = Home,
                ) {
                    koreDestinations(
                        graph = WithFrame,
                        navController = nav,
                        registry = registry,
                    )
                }
            }
        }
        onNodeWithText(text = "Shell 1").assertIsDisplayed()
        runOnIdle { nav.apply(command = openRoute(route = Section)) }
        onNodeWithText(text = "Section").assertIsDisplayed()
        onNodeWithText(text = "Shell 1").assertIsDisplayed()
        runOnIdle { nav.apply(command = openRoute(route = Manual)) }
        onNodeWithText(text = "Outside").assertIsDisplayed()
        onNodeWithText(text = "Shell 1").assertDoesNotExist()
        onNodeWithText(text = "Host 1").assertIsDisplayed()
        runOnIdle { nav.popBackStack() }
        onNodeWithText(text = "Section").assertIsDisplayed()
        onNodeWithText(text = "Shell 2").assertIsDisplayed()
        onNodeWithText(text = "Host 1").assertIsDisplayed()
        runOnIdle {
            assertEquals(
                expected = 1,
                actual = hosts,
            )
        }
    }

    @Test
    fun givenAnotherGraph_whenShowingDialogAndSheet_thenKeepsShellInstance() = runComposeUiTest {
        lateinit var nav: NavHostController
        var shells = 0
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                testDestination<Home>(
                    serialName = "home",
                    graph = WithFrame,
                ) { BasicText(text = "Home") },
                testDestination<Notice>(
                    serialName = "notice",
                    kind = DestinationKind.Dialog,
                    graph = WithTransition,
                ) { BasicText(text = "Notice") },
                testDestination<Sheet>(
                    serialName = "sheet",
                    kind = DestinationKind.BottomSheet,
                    graph = WithTransition,
                ) { BasicText(text = "Sheet") },
            ),
            shells = listOf(
                element = KoreShellEntry(key = Frame::class) { content ->
                    val instance = remember { ++shells }
                    Row {
                        BasicText(text = "Shell $instance")
                        content()
                    }
                },
            ),
        )
        assertNull(actual = registry.transition(destination = registry.destinations[1]))
        assertNull(actual = registry.transition(destination = registry.destinations[2]))
        startTestKoin(registry = registry)
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Home,
                navController = nav,
            )
        }
        onNodeWithText(text = "Shell 1").assertIsDisplayed()
        runOnIdle { nav.apply(command = openRoute(route = Notice)) }
        onNodeWithText(text = "Notice").assertIsDisplayed()
        onNodeWithText(text = "Shell 1").assertExists()
        runOnIdle { nav.apply(command = openRoute(route = Sheet)) }
        onNodeWithText(text = "Sheet").assertIsDisplayed()
        onNodeWithText(text = "Shell 1").assertExists()
        runOnIdle {
            nav.popBackStack()
            nav.popBackStack()
        }
        onNodeWithText(text = "Shell 1").assertIsDisplayed()
        runOnIdle {
            assertEquals(
                expected = 1,
                actual = shells,
            )
        }
    }

    @Test
    fun givenMultipleTransitions_whenNavigating_thenPrefersScreenOverGraphAndHost() = runComposeUiTest {
        val events = mutableSetOf<String>()

        fun transition(label: String) = object : NavTransition {
            override fun AnimatedContentTransitionScope<NavBackStackEntry>.enter(): EnterTransition {
                events += label
                return EnterTransition.None
            }
        }
        startTestKoin(
            registry = KoreDestinationRegistry(
                destinations = listOf(
                    testDestination<Home>(serialName = "home") { BasicText(text = "Home") },
                    testDestination<Section>(
                        serialName = "section",
                        graph = WithTransition,
                    ) { BasicText(text = "Section") },
                    testDestination<Manual>(
                        serialName = "screen",
                        graph = WithTransition,
                        transition = ScreenTransition::class,
                    ) { BasicText(text = "Screen") },
                    testDestination<RecordRoute>(serialName = "record") { BasicText(text = "Record") },
                ),
                transitions = listOf(
                    KoreTransitionEntry(
                        key = GraphTransition::class,
                        transition = transition(label = "graph"),
                    ),
                    KoreTransitionEntry(
                        key = ScreenTransition::class,
                        transition = transition(label = "screen"),
                    ),
                ),
            ),
        )
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Home,
                navController = nav,
                transition = transition(label = "host"),
            )
        }

        fun verify(
            route: Any,
            text: String,
            expected: String,
        ) {
            runOnIdle {
                events.clear()
                nav.apply(command = openRoute(route = route))
            }
            onNodeWithText(text = text).assertIsDisplayed()
            runOnIdle {
                assertEquals(
                    expected = setOf(element = expected),
                    actual = events,
                )
            }
        }
        verify(
            route = Section,
            text = "Section",
            expected = "graph",
        )
        verify(
            route = Manual,
            text = "Screen",
            expected = "screen",
        )
        verify(
            route = RecordRoute(id = 1),
            text = "Record",
            expected = "host",
        )
    }

    private fun hostRegistry(onHome: (Model) -> Unit) = KoreDestinationRegistry(
        destinations = listOf(
            testDestination<Home>(serialName = "home") {
                onHome(entryModel())
                BasicText(text = "Home")
            },
            testDestination<RecordRoute>(serialName = "record") {
                onHome(entryModel())
                BasicText(text = "Record")
            },
            testDestination<Section>(serialName = "section") { BasicText(text = "Section") },
            testDestination<PanelHome>(
                serialName = "panel",
                graph = PanelGraph,
            ) { BasicText(text = "Panel") },
            testDestination<PanelDetails>(
                serialName = "panel-details",
                graph = PanelGraph,
            ) { BasicText(text = "Panel details") },
        ),
    )

    @Serializable internal data object Manual

    private object GraphTransition : KoreTransitionKey

    private object ScreenTransition : KoreTransitionKey

    private object WithTransition : KoreGraph(transition = GraphTransition)
}
