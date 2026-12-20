package com.keltam.kore.navigation

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.BasicText
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.UncaughtIntentErrors
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class KoreNavigationResultsTest {
    @AfterTest
    fun closeKoin() = closeNavigation()

    @Test
    @OptIn(KoreInternalApi::class)
    fun givenBackResult_whenDelivering_thenPreservesOrderAndReportsIncompatibleIntent() = runComposeUiTest {
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        val received = mutableListOf<Intent>()
        lateinit var receiver: Model
        lateinit var nav: NavHostController
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                testDestination<Home>(serialName = "home") {
                    receiver = entryModel()
                    BasicText(text = "Home")
                },
                testDestination<Section>(serialName = "section") { BasicText(text = "Section") },
            ),
        )
        startTestKoin(registry = registry) { model ->
            model.bindKoreIntents(
                decoder = null,
                acceptsResult = { it is Intent },
            ) {
                assertTrue(actual = nav.currentDestination?.hasRoute<Home>() == true)
                received.add(element = it)
            }
        }
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Home,
                navController = nav,
            )
        }
        onNodeWithText(text = "Home").assertIsDisplayed()
        runOnIdle { nav.apply(command = openRoute(route = Section)) }
        onNodeWithText(text = "Section").assertIsDisplayed()
        runOnIdle {
            nav.apply(
                command = NavCommand.Back(
                    viewModel = "Producer",
                    action = "close",
                    result = Intent.Received,
                ),
            )
            receiver.execUiIntent(intent = Intent.Subsequent)
        }
        waitUntil { received.size == 2 }
        runOnIdle {
            assertEquals(
                expected = listOf(Intent.Received, Intent.Subsequent),
                actual = received,
            )
            nav.apply(command = openRoute(route = Section))
        }
        onNodeWithText(text = "Section").assertIsDisplayed()
        runOnIdle {
            nav.apply(
                command = NavCommand.Back(
                    viewModel = "Producer",
                    action = "close",
                    result = Unit,
                ),
            )
            assertTrue(actual = "Producer.close" in errors.single().message.orEmpty())
        }
    }

    @Test
    fun givenPendingResult_whenReceiverComposes_thenDeliversResult() = runComposeUiTest {
        val received = mutableListOf<Intent>()
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        startTestKoin(registry = testRegistry()) { model ->
            bindResults(
                model = model,
                received = received,
            )
        }
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Home,
                navController = nav,
            )
        }
        onNodeWithText(text = "Home").assertIsDisplayed()
        runOnIdle {
            nav.navigate(route = Section)
            nav.navigate(route = RecordRoute(id = 1))
            nav.apply(
                command = NavCommand.Back(
                    viewModel = "Producer",
                    action = "close",
                    result = Intent.Received,
                ),
            )
            assertTrue(actual = errors.isEmpty())
            assertTrue(actual = received.isEmpty())
        }
        waitUntil { received.isNotEmpty() }
        onNodeWithText(text = "Section").assertIsDisplayed()
        runOnIdle {
            assertEquals(
                expected = listOf<Intent>(element = Intent.Received),
                actual = received,
            )
            assertTrue(actual = errors.isEmpty())
        }
    }

    @Test
    fun givenBackWithResult_whenGuardRedirects_thenReportsDiscardedResultAndUsesFinalHost() = runComposeUiTest {
        val received = mutableListOf<Intent>()
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        var decision: GuardResult = GuardResult.Allow
        lateinit var navigate: (NavCommand) -> Unit
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                testDestination<Section>(
                    serialName = "section",
                    guards = listOf(element = ScreenGuard::class),
                ) { BasicText(text = "Protected screen") },
                testDestination<Home>(serialName = "home") {
                    navigate = LocalKoreNavigation.current
                    BasicText(text = "Home")
                },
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
        startTestKoin(registry = registry) { model ->
            bindResults(
                model = model,
                received = received,
            )
        }
        lateinit var main: NavHostController
        lateinit var panel: NavHostController
        setContent {
            main = rememberNavController()
            panel = rememberNavController()
            KoreNavigationScope(registry = registry) {
                Row {
                    KoreNavHost(
                        start = Section,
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
        onNodeWithText(text = "Protected screen").assertIsDisplayed()
        runOnIdle { main.navigate(route = Home) }
        onNodeWithText(text = "Home").assertIsDisplayed()
        runOnIdle {
            decision = GuardResult.Redirect(route = PanelDetails)
            navigate(
                NavCommand.Back(
                    viewModel = "Producer",
                    action = "close",
                    result = Intent.Received,
                ),
            )
        }
        onNodeWithText(text = "Details").assertIsDisplayed()
        onNodeWithText(text = "Home").assertIsDisplayed()
        runOnIdle {
            assertNull(actual = panel.previousBackStackEntry)
            assertTrue(actual = main.previousBackStackEntry?.destination?.hasRoute<Section>() == true)
            assertTrue(actual = "discarded result" in errors.single().message.orEmpty())
            assertTrue(actual = received.isEmpty())
        }
    }

    @OptIn(KoreInternalApi::class)
    private fun bindResults(
        model: Model,
        received: MutableList<Intent>,
    ) {
        model.bindKoreIntents(
            decoder = null,
            acceptsResult = { it is Intent },
        ) { received.add(element = it) }
    }
}
