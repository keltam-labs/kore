package com.keltam.kore.navigation

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import androidx.savedstate.SavedState
import com.keltam.kore.DestinationKind
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.UncaughtIntentErrors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class KoreNavigationGuardsTest {
    @AfterTest
    fun closeKoin() = closeNavigation()

    @Test
    fun givenGuardedStart_whenMounting_thenChecksGraphAndScreenBeforeRendering() = runComposeUiTest {
        val checks = mutableListOf<String>()
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                element = testDestination<Home>(
                    serialName = "home",
                    graph = ProtectedGraph,
                    guards = listOf(ScreenGuard::class, GraphGuard::class),
                ) {
                    assertEquals(
                        expected = listOf("graph", "screen"),
                        actual = checks,
                    )
                    BasicText(text = "Home")
                },
            ),
            guards = listOf(
                KoreGuardEntry(key = GraphGuard::class) {
                    Guard {
                        checks.add(element = "graph")
                        GuardResult.Allow
                    }
                },
                KoreGuardEntry(key = ScreenGuard::class) {
                    Guard {
                        checks.add(element = "screen")
                        GuardResult.Allow
                    }
                },
            ),
        )
        startTestKoin(registry = registry)
        setContent { KoreNavHost(start = Home) }
        onNodeWithText(text = "Home").assertIsDisplayed()
    }

    @Test
    fun givenSuspendedGuards_whenNavigatingByText_thenRedirectClearsStack() = runComposeUiTest {
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val results = mutableListOf<KoreNavigationResult>()
        var redirectChecks = 0
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                testDestination<Home>(serialName = "home") { BasicText(text = "Home") },
                testDestination<RecordRoute>(serialName = "record") { BasicText(text = "Record") },
                testDestination<Section>(
                    serialName = "section",
                    graph = ProtectedGraph,
                ) { BasicText(text = "ProtectedGraph") },
                testDestination<Exit>(
                    serialName = "exit",
                    guards = listOf(element = ScreenGuard::class),
                ) { BasicText(text = "Exit") },
            ),
            guards = listOf(
                KoreGuardEntry(key = GraphGuard::class) {
                    Guard {
                        entered.complete(value = Unit)
                        withContext(context = Dispatchers.Default) { gate.await() }
                        GuardResult.Redirect(route = Exit)
                    }
                },
                KoreGuardEntry(key = ScreenGuard::class) {
                    Guard {
                        redirectChecks++
                        GuardResult.Allow
                    }
                },
            ),
        )
        startTestKoin(registry = registry)
        val navigation = KoreNavigation()
        lateinit var scope: CoroutineScope
        lateinit var nav: NavHostController
        setContent {
            scope = rememberCoroutineScope()
            nav = rememberNavController()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) {
                KoreNavHost(
                    start = Home,
                    navController = nav,
                )
            }
        }
        runOnIdle {
            val uiThread = Thread.currentThread()
            nav.addOnDestinationChangedListener {
                _,
                _,
                _,
                ->
                assertSame(
                    expected = uiThread,
                    actual = Thread.currentThread(),
                )
            }
            scope.launch {
                results.add(
                    element = navigation.navigate(
                        type = "nonexistent",
                        json = "{}",
                    ),
                )
                results.add(
                    element = navigation.navigate(
                        type = "record",
                        json = "{}",
                    ),
                )
                results.add(
                    element = navigation.navigate(
                        type = "record",
                        json = """{"id":1}""",
                    ),
                )
                results.add(
                    element = withContext(context = Dispatchers.Default) {
                        navigation.navigate(
                            type = "section",
                            json = "{}",
                        )
                    },
                )
            }
        }
        waitUntil { entered.isCompleted }
        onNodeWithText(text = "Record").assertIsDisplayed()
        runOnIdle { gate.complete(value = Unit) }
        waitUntil { results.size == 4 }
        onNodeWithText(text = "Exit").assertIsDisplayed()
        runOnIdle {
            assertNull(actual = nav.previousBackStackEntry)
            assertEquals(
                expected = 1,
                actual = redirectChecks,
            )
            assertEquals(
                expected = KoreNavigationResult.UnknownRoute,
                actual = results[0],
            )
            assertIs<KoreNavigationResult.InvalidArguments>(value = results[1])
            assertEquals(
                expected = KoreNavigationResult.Navigated(route = RecordRoute(id = 1)),
                actual = results[2],
            )
            assertEquals(
                expected = KoreNavigationResult.Navigated(route = Exit),
                actual = results[3],
            )
        }
    }

    @Test
    fun givenActiveEntry_whenRevalidating_thenDetectsRedirectCycle() = runComposeUiTest {
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        val navigation = KoreNavigation()
        var redirect: GuardResult = GuardResult.Allow
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                testDestination<Home>(
                    serialName = "home",
                    graph = ProtectedGraph,
                ) { BasicText(text = "Home") },
                testDestination<Exit>(
                    serialName = "exit",
                    guards = listOf(element = ScreenGuard::class),
                ) { BasicText(text = "Exit") },
            ),
            guards = listOf(
                KoreGuardEntry(key = GraphGuard::class) {
                    Guard {
                        if (redirect != GuardResult.Allow) {
                            navigation.revalidate()
                        }
                        redirect
                    }
                },
                KoreGuardEntry(key = ScreenGuard::class) {
                    Guard {
                        GuardResult.Allow
                    }
                },
            ),
        )
        startTestKoin(registry = registry)
        lateinit var scope: CoroutineScope
        setContent {
            scope = rememberCoroutineScope()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) { KoreNavHost(start = Home) }
        }
        onNodeWithText(text = "Home").assertIsDisplayed()
        runOnIdle {
            redirect = GuardResult.Redirect(route = Home)
            scope.launch { navigation.revalidate() }
        }
        waitUntil { errors.isNotEmpty() }
        runOnIdle {
            assertTrue(actual = "Redirect cycle" in errors.single().message.orEmpty())
            redirect = GuardResult.Redirect(route = Exit)
            scope.launch { navigation.revalidate() }
        }
        onNodeWithText(text = "Exit").assertIsDisplayed()
    }

    @Test
    fun givenCustomNavHost_whenInstallingDestinations_thenChecksScreenGuard() = runComposeUiTest {
        val registry = guardedRegistry { GuardResult.Redirect(route = Exit) }
        startTestKoin(registry = registry)
        setContent {
            val nav = rememberNavController()
            NavHost(
                navController = nav,
                startDestination = Section,
            ) {
                koreDestinations(
                    graph = Main,
                    navController = nav,
                    registry = registry,
                )
            }
        }
        onNodeWithText(text = "Exit").assertIsDisplayed()
        onNodeWithText(text = "Protected screen").assertDoesNotExist()
    }

    @Test
    fun givenDialog_whenDismissed_thenRevalidatesUnderlyingScreen() = runComposeUiTest {
        var decision: GuardResult = GuardResult.Allow
        var checks = 0
        val registry = guardedRegistry {
            checks++
            decision
        }
        startTestKoin(registry = registry)
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Section,
                navController = nav,
            )
        }
        onNodeWithText(text = "Protected screen").assertIsDisplayed()
        runOnIdle { nav.navigate(route = Notice) }
        onNodeWithText(text = "Notice").assertIsDisplayed()
        onNodeWithText(text = "Protected screen").assertExists()
        runOnIdle {
            assertEquals(
                expected = 1,
                actual = checks,
            )
            decision = GuardResult.Redirect(route = Exit)
            nav.popBackStack()
        }
        onNodeWithText(text = "Exit").assertIsDisplayed()
        runOnIdle {
            assertEquals(
                expected = 2,
                actual = checks,
            )
        }
    }

    @Test
    fun givenAuthorizedScreen_whenRestoringDialog_thenKeepsScreenVisible() = runComposeUiTest {
        var checks = 0
        val registry = guardedRegistry {
            checks++
            GuardResult.Allow
        }
        startTestKoin(registry = registry)
        lateinit var nav: NavHostController
        val restored = mutableStateOf<SavedState?>(value = null)
        setContent {
            val state = restored.value
            key(state != null) {
                nav = rememberNavController()
                remember(key1 = nav) { state?.let(block = nav::restoreState) }
                KoreNavHost(
                    start = Home,
                    navController = nav,
                )
            }
        }
        onNodeWithText(text = "Home").assertIsDisplayed()
        runOnIdle { nav.navigate(route = Section) }
        onNodeWithText(text = "Protected screen").assertIsDisplayed()
        runOnIdle { nav.navigate(route = Notice) }
        onNodeWithText(text = "Notice").assertIsDisplayed()
        runOnIdle { restored.value = checkNotNull(value = nav.saveState()) }
        onNodeWithText(text = "Notice").assertIsDisplayed()
        onNodeWithText(text = "Protected screen").assertExists()
        runOnIdle {
            assertEquals(
                expected = 1,
                actual = checks,
            )
        }
    }

    @Test
    fun givenReentrantGuard_whenItInvalidatesAnOrder_thenOnlyTheAppliedNavigationEntersHistory() = runComposeUiTest {
        val navigation = KoreNavigation()
        val done = CompletableDeferred<KoreNavigationResult>()
        val registry = guardedRegistry {
            navigation.revalidate()
            assertEquals(
                expected = KoreNavigationResult.Navigated(route = Exit),
                actual = navigation.navigate(
                    type = "exit",
                    json = "{}",
                ),
            )
            GuardResult.Allow
        }
        startTestKoin(registry = registry)
        lateinit var scope: CoroutineScope
        setContent {
            scope = rememberCoroutineScope()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) { KoreNavHost(start = Home) }
        }
        onNodeWithText(text = "Home").assertIsDisplayed()
        runOnIdle {
            scope.launch {
                done.complete(
                    value = navigation.navigate(
                        type = "section",
                        json = "{}",
                    ),
                )
            }
        }
        waitUntil { done.isCompleted }
        onNodeWithText(text = "Exit").assertIsDisplayed()
        assertEquals(
            expected = KoreNavigationResult.Cancelled,
            actual = done.await(),
        )
        assertEquals(
            expected = "exit",
            actual = navigation.history.value
                .single()
                .to.type,
        )
    }

    @Test
    fun givenStartRedirect_whenMounting_thenUsesSiblingHost() = runComposeUiTest {
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                testDestination<Section>(
                    serialName = "section",
                    guards = listOf(element = ScreenGuard::class),
                ) { BasicText(text = "Protected screen") },
                testDestination<PanelHome>(
                    serialName = "panel",
                    graph = PanelGraph,
                ) { BasicText(text = "Panel") },
                testDestination<PanelDetails>(
                    serialName = "detail",
                    graph = PanelGraph,
                ) { BasicText(text = "Details") },
            ),
            guards = listOf(
                element = KoreGuardEntry(
                    key = ScreenGuard::class,
                ) { Guard { GuardResult.Redirect(route = PanelDetails) } },
            ),
        )
        startTestKoin(registry = registry)
        setContent {
            KoreNavigationScope(registry = registry) {
                Row {
                    KoreNavHost(start = Section)
                    KoreNavHost(
                        start = PanelHome,
                        host = Panel,
                    )
                }
            }
        }
        onNodeWithText(text = "Details").assertIsDisplayed()
        onNodeWithText(text = "Panel").assertDoesNotExist()
        onNodeWithText(text = "Protected screen").assertDoesNotExist()
    }

    @Test
    fun givenFailingStartGuard_whenMounting_thenReportsFailureAndShowsStart() = runComposeUiTest {
        val failure = IllegalStateException("Initial guard failed")
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        startTestKoin(registry = guardedRegistry { throw failure })
        setContent { KoreNavHost(start = Section) }
        onNodeWithText(text = "Protected screen").assertIsDisplayed()
        runOnIdle {
            assertSameError(
                expected = failure,
                actual = errors.single(),
            )
        }
    }

    @Test
    fun givenCustomHost_whenStartGuardFails_thenShowsStart() = runComposeUiTest {
        val failure = IllegalStateException("Initial guard failed")
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        val registry = guardedRegistry { throw failure }
        startTestKoin(registry = registry)
        setContent {
            val nav = rememberNavController()
            NavHost(
                navController = nav,
                startDestination = Section,
            ) {
                koreDestinations(
                    graph = Main,
                    navController = nav,
                    registry = registry,
                )
            }
        }
        onNodeWithText(text = "Protected screen").assertIsDisplayed()
        runOnIdle {
            assertSameError(
                expected = failure,
                actual = errors.single(),
            )
        }
    }

    @Test
    fun givenFailingGuard_whenNavigating_thenFailureKeepsTheScreenAndHistory() = runComposeUiTest {
        val failure = IllegalStateException("Guard failed")
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        val navigation = KoreNavigation()
        val registry = guardedRegistry { throw failure }
        startTestKoin(registry = registry)
        lateinit var router: KoreHostRouter
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) {
                router = checkNotNull(value = LocalKoreHostRouter.current)
                KoreNavHost(
                    start = Home,
                    navController = nav,
                )
            }
        }
        onNodeWithText(text = "Home").assertIsDisplayed()
        runOnIdle {
            router.dispatch(
                source = nav,
                command = openRoute(route = Section),
            )
        }
        waitUntil { errors.isNotEmpty() }
        val result = navigation.navigate(
            type = "section",
            json = "{}",
        )
        assertSameError(
            expected = failure,
            actual = assertIs<KoreNavigationResult.Failed>(value = result).error,
        )
        assertTrue(actual = navigation.history.value.isEmpty())
        onNodeWithText(text = "Home").assertIsDisplayed()
        runOnIdle {
            assertSameError(
                expected = failure,
                actual = errors.single(),
            )
        }
    }

    @Test
    fun givenTextNavigation_whenInterrupted_thenDistinguishesMissingHostCycleAndCancellation() = runComposeUiTest {
        var result: GuardResult = GuardResult.Redirect(route = Section)
        var cancelled = false
        val navigation = KoreNavigation()
        val registry = guardedRegistry {
            if (cancelled) {
                throw CancellationException("Guard cancelled")
            }
            result
        }
        startTestKoin(registry = registry)
        assertIs<KoreNavigationResult.Failed>(
            value = navigation.navigate(
                type = "section",
                json = "{}",
            ),
        )
        setContent {
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) { KoreNavHost(start = Home) }
        }
        onNodeWithText(text = "Home").assertIsDisplayed()
        val cycle = assertIs<KoreNavigationResult.Failed>(
            value = navigation.navigate(
                type = "section",
                json = "{}",
            ),
        )
        assertTrue(actual = "Redirect cycle" in cycle.error.message.orEmpty())
        runOnIdle {
            result = GuardResult.Allow
            cancelled = true
        }
        assertFailsWith<CancellationException> {
            navigation.navigate(
                type = "section",
                json = "{}",
            )
        }
        onNodeWithText(text = "Home").assertIsDisplayed()
    }

    @Test
    @OptIn(KoreInternalApi::class)
    fun givenSavedGuardedScreen_whenRestored_thenActiveScreenWaitsForApproval() = runComposeUiTest {
        val navigation = KoreNavigation()
        val entered = CompletableDeferred<Unit>()
        val resume = CompletableDeferred<Unit>()
        var suspendGuard = false
        lateinit var nav: NavHostController
        val registry = guardedRegistry {
            if (suspendGuard) {
                entered.complete(value = Unit)
                resume.await()
            }
            GuardResult.Allow
        }
        startTestKoin(registry = registry)
        setContent {
            nav = rememberNavController()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) {
                KoreNavHost(
                    start = Home,
                    navController = nav,
                )
            }
        }
        onNodeWithText(text = "Home").assertIsDisplayed()
        assertEquals(
            expected = KoreNavigationResult.Navigated(route = Section),
            actual = navigation.navigate(
                type = "section",
                json = "{}",
            ),
        )
        onNodeWithText(text = "Protected screen").assertIsDisplayed()
        val model = checkNotNull(value = navigation.activeScreen(host = MainHost)?.viewModel)
        runOnIdle {
            assertTrue(
                actual = nav.popBackStack(
                    route = Home,
                    inclusive = false,
                    saveState = true,
                ),
            )
        }
        onNodeWithText(text = "Home").assertIsDisplayed()

        runOnIdle {
            suspendGuard = true
            nav.navigate(route = Section) { restoreState = true }
        }
        waitUntil { entered.isCompleted }
        assertNull(actual = navigation.activeScreen(host = MainHost))
        onNodeWithText(text = "Protected screen").assertDoesNotExist()

        runOnIdle { resume.complete(value = Unit) }
        onNodeWithText(text = "Protected screen").assertIsDisplayed()
        assertSame(
            expected = model,
            actual = navigation.activeScreen(host = MainHost)?.viewModel,
        )
    }

    @Test
    @OptIn(KoreInternalApi::class)
    fun givenGuardedScreen_whenRedirectedToAnotherHost_thenActiveScreenHidesDeniedEntry() = runComposeUiTest {
        val navigation = KoreNavigation()
        var decision: GuardResult = GuardResult.Allow
        lateinit var main: NavHostController
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                testDestination<Section>(
                    serialName = "section",
                    guards = listOf(element = ScreenGuard::class),
                ) { BasicText(text = "Protected screen") },
                testDestination<PanelHome>(
                    serialName = "panel",
                    graph = PanelGraph,
                ) { BasicText(text = "Panel") },
                testDestination<PanelDetails>(
                    serialName = "detail",
                    graph = PanelGraph,
                ) { BasicText(text = "Details") },
            ),
            guards = listOf(element = KoreGuardEntry(key = ScreenGuard::class) { Guard { decision } }),
        )
        startTestKoin(registry = registry)
        setContent {
            main = rememberNavController()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) {
                Row {
                    KoreNavHost(
                        start = Section,
                        navController = main,
                    )
                    KoreNavHost(
                        start = PanelHome,
                        host = Panel,
                    )
                }
            }
        }
        onNodeWithText(text = "Protected screen").assertIsDisplayed()
        checkNotNull(value = navigation.activeScreen(host = MainHost)?.viewModel)

        runOnIdle { decision = GuardResult.Redirect(route = PanelDetails) }
        navigation.revalidate()
        onNodeWithText(text = "Details").assertIsDisplayed()
        onNodeWithText(text = "Protected screen").assertDoesNotExist()
        runOnIdle { assertTrue(actual = main.currentBackStackEntry?.destination?.hasRoute<Section>() == true) }
        assertNull(actual = navigation.activeScreen(host = MainHost))
        assertEquals(
            expected = "detail",
            actual = navigation.activeScreen(host = Panel)?.route?.type,
        )
    }

    private fun guardedRegistry(check: suspend () -> GuardResult) = KoreDestinationRegistry(
        destinations = listOf(
            testDestination<Home>(serialName = "home") { BasicText(text = "Home") },
            testDestination<Section>(
                serialName = "section",
                guards = listOf(element = ScreenGuard::class),
            ) { BasicText(text = "Protected screen") },
            testDestination<Exit>(serialName = "exit") { BasicText(text = "Exit") },
            testDestination<Notice>(
                serialName = "notice",
                kind = DestinationKind.Dialog,
            ) { BasicText(text = "Notice") },
        ),
        guards = listOf(element = KoreGuardEntry(key = ScreenGuard::class) { Guard { check() } }),
    )

    /** Coroutines may copy the exception during stack trace recovery, so compare type and message. */
    private fun assertSameError(
        expected: Throwable,
        actual: Throwable?,
    ) {
        assertEquals(
            expected = expected::class,
            actual = actual?.let { it::class },
        )
        assertEquals(
            expected = expected.message,
            actual = actual?.message,
        )
    }
}
