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
    fun cerrarKoin() = cerrarNavegacion()

    @Test
    fun givenGuardedStart_whenMounting_thenChecksGraphAndScreenBeforeRendering() = runComposeUiTest {
        val checks = mutableListOf<String>()
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                element = destino<Inicio>(
                    serialName = "inicio",
                    graph = Protegido,
                    guards = listOf(Pantalla::class, Grafo::class),
                ) {
                    assertEquals(
                        expected = listOf("grafo", "pantalla"),
                        actual = checks,
                    )
                    BasicText(text = "Inicio")
                },
            ),
            guards = listOf(
                KoreGuardEntry(key = Grafo::class) {
                    Guard {
                        checks.add(element = "grafo")
                        GuardResult.Allow
                    }
                },
                KoreGuardEntry(key = Pantalla::class) {
                    Guard {
                        checks.add(element = "pantalla")
                        GuardResult.Allow
                    }
                },
            ),
        )
        iniciarKoin(registry = registry)
        setContent { KoreNavHost(start = Inicio) }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
    }

    @Test
    fun givenSuspendedGuards_whenNavigatingByText_thenRedirectClearsStack() = runComposeUiTest {
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val results = mutableListOf<KoreNavigationResult>()
        var redirectChecks = 0
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                destino<Inicio>(serialName = "inicio") { BasicText(text = "Inicio") },
                destino<Ficha>(serialName = "ficha") { BasicText(text = "Ficha") },
                destino<Seccion>(
                    serialName = "seccion",
                    graph = Protegido,
                ) { BasicText(text = "Protegido") },
                destino<Salida>(
                    serialName = "salida",
                    guards = listOf(element = Pantalla::class),
                ) { BasicText(text = "Salida") },
            ),
            guards = listOf(
                KoreGuardEntry(key = Grafo::class) {
                    Guard {
                        entered.complete(value = Unit)
                        withContext(context = Dispatchers.Default) { gate.await() }
                        GuardResult.Redirect(route = Salida)
                    }
                },
                KoreGuardEntry(key = Pantalla::class) {
                    Guard {
                        redirectChecks++
                        GuardResult.Allow
                    }
                },
            ),
        )
        iniciarKoin(registry = registry)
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
                    start = Inicio,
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
                        type = "inexistente",
                        json = "{}",
                    ),
                )
                results.add(
                    element = navigation.navigate(
                        type = "ficha",
                        json = "{}",
                    ),
                )
                results.add(
                    element = navigation.navigate(
                        type = "ficha",
                        json = """{"id":1}""",
                    ),
                )
                results.add(
                    element = withContext(
                        context = Dispatchers.Default,
                    ) {
                        navigation.navigate(
                            type = "seccion",
                            json = "{}",
                        )
                    },
                )
            }
        }
        waitUntil { entered.isCompleted }
        onNodeWithText(text = "Ficha").assertIsDisplayed()
        runOnIdle { gate.complete(value = Unit) }
        waitUntil { results.size == 4 }
        onNodeWithText(text = "Salida").assertIsDisplayed()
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
                expected = KoreNavigationResult.Navigated(route = Ficha(id = 1)),
                actual = results[2],
            )
            assertEquals(
                expected = KoreNavigationResult.Navigated(route = Salida),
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
                destino<Inicio>(
                    serialName = "inicio",
                    graph = Protegido,
                ) { BasicText(text = "Inicio") },
                destino<Salida>(
                    serialName = "salida",
                    guards = listOf(element = Pantalla::class),
                ) { BasicText(text = "Salida") },
            ),
            guards = listOf(
                KoreGuardEntry(key = Grafo::class) {
                    Guard {
                        if (redirect != GuardResult.Allow) {
                            navigation.revalidate()
                        }
                        redirect
                    }
                },
                KoreGuardEntry(key = Pantalla::class) {
                    Guard {
                        GuardResult.Allow
                    }
                },
            ),
        )
        iniciarKoin(registry = registry)
        lateinit var scope: CoroutineScope
        setContent {
            scope = rememberCoroutineScope()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) { KoreNavHost(start = Inicio) }
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        runOnIdle {
            redirect = GuardResult.Redirect(route = Inicio)
            scope.launch { navigation.revalidate() }
        }
        waitUntil { errors.isNotEmpty() }
        runOnIdle {
            assertTrue(actual = "Ciclo de redirects" in errors.single().message.orEmpty())
            redirect = GuardResult.Redirect(route = Salida)
            scope.launch { navigation.revalidate() }
        }
        onNodeWithText(text = "Salida").assertIsDisplayed()
    }

    @Test
    fun givenCustomNavHost_whenInstallingDestinations_thenChecksScreenGuard() = runComposeUiTest {
        val registry = registroProtegido { GuardResult.Redirect(route = Salida) }
        iniciarKoin(registry = registry)
        setContent {
            val nav = rememberNavController()
            NavHost(
                navController = nav,
                startDestination = Seccion,
            ) {
                koreDestinations(
                    graph = Main,
                    navController = nav,
                    registry = registry,
                )
            }
        }
        onNodeWithText(text = "Salida").assertIsDisplayed()
        onNodeWithText(text = "Protegida").assertDoesNotExist()
    }

    @Test
    fun givenDialog_whenDismissed_thenRevalidatesUnderlyingScreen() = runComposeUiTest {
        var decision: GuardResult = GuardResult.Allow
        var checks = 0
        val registry = registroProtegido {
            checks++
            decision
        }
        iniciarKoin(registry = registry)
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Seccion,
                navController = nav,
            )
        }
        onNodeWithText(text = "Protegida").assertIsDisplayed()
        runOnIdle { nav.navigate(route = Aviso) }
        onNodeWithText(text = "Aviso").assertIsDisplayed()
        onNodeWithText(text = "Protegida").assertExists()
        runOnIdle {
            assertEquals(
                expected = 1,
                actual = checks,
            )
            decision = GuardResult.Redirect(route = Salida)
            nav.popBackStack()
        }
        onNodeWithText(text = "Salida").assertIsDisplayed()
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
        val registry = registroProtegido {
            checks++
            GuardResult.Allow
        }
        iniciarKoin(registry = registry)
        lateinit var nav: NavHostController
        val restored = mutableStateOf<SavedState?>(value = null)
        setContent {
            val state = restored.value
            key(state != null) {
                nav = rememberNavController()
                remember(key1 = nav) { state?.let(block = nav::restoreState) }
                KoreNavHost(
                    start = Inicio,
                    navController = nav,
                )
            }
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        runOnIdle { nav.navigate(route = Seccion) }
        onNodeWithText(text = "Protegida").assertIsDisplayed()
        runOnIdle { nav.navigate(route = Aviso) }
        onNodeWithText(text = "Aviso").assertIsDisplayed()
        runOnIdle { restored.value = checkNotNull(value = nav.saveState()) }
        onNodeWithText(text = "Aviso").assertIsDisplayed()
        onNodeWithText(text = "Protegida").assertExists()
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
        val registry = registroProtegido {
            navigation.revalidate()
            assertEquals(
                expected = KoreNavigationResult.Navigated(route = Salida),
                actual = navigation.navigate(
                    type = "salida",
                    json = "{}",
                ),
            )
            GuardResult.Allow
        }
        iniciarKoin(registry = registry)
        lateinit var scope: CoroutineScope
        setContent {
            scope = rememberCoroutineScope()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) { KoreNavHost(start = Inicio) }
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        runOnIdle {
            scope.launch {
                done.complete(
                    value = navigation.navigate(
                        type = "seccion",
                        json = "{}",
                    ),
                )
            }
        }
        waitUntil { done.isCompleted }
        onNodeWithText(text = "Salida").assertIsDisplayed()
        assertEquals(
            expected = KoreNavigationResult.Cancelled,
            actual = done.await(),
        )
        assertEquals(
            expected = "salida",
            actual = navigation.history.value
                .single()
                .to.type,
        )
    }

    @Test
    fun givenStartRedirect_whenMounting_thenUsesSiblingHost() = runComposeUiTest {
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                destino<Seccion>(
                    serialName = "seccion",
                    guards = listOf(element = Pantalla::class),
                ) { BasicText(text = "Protegida") },
                destino<PanelInicio>(
                    serialName = "panel",
                    graph = GrafoPanel,
                ) { BasicText(text = "Panel") },
                destino<DetallePanel>(
                    serialName = "detalle",
                    graph = GrafoPanel,
                ) { BasicText(text = "Detalle") },
            ),
            guards = listOf(
                element = KoreGuardEntry(
                    key = Pantalla::class,
                ) { Guard { GuardResult.Redirect(route = DetallePanel) } },
            ),
        )
        iniciarKoin(registry = registry)
        setContent {
            KoreNavigationScope(registry = registry) {
                Row {
                    KoreNavHost(start = Seccion)
                    KoreNavHost(
                        start = PanelInicio,
                        host = Panel,
                    )
                }
            }
        }
        onNodeWithText(text = "Detalle").assertIsDisplayed()
        onNodeWithText(text = "Panel").assertDoesNotExist()
        onNodeWithText(text = "Protegida").assertDoesNotExist()
    }

    @Test
    fun givenFailingStartGuard_whenMounting_thenReportsFailureAndShowsStart() = runComposeUiTest {
        val failure = IllegalStateException("Fallo del guard inicial")
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        iniciarKoin(registry = registroProtegido { throw failure })
        setContent { KoreNavHost(start = Seccion) }
        onNodeWithText(text = "Protegida").assertIsDisplayed()
        runOnIdle {
            assertMismoError(
                esperado = failure,
                actual = errors.single(),
            )
        }
    }

    @Test
    fun givenCustomHost_whenStartGuardFails_thenShowsStart() = runComposeUiTest {
        val failure = IllegalStateException("Fallo del guard inicial")
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        val registry = registroProtegido { throw failure }
        iniciarKoin(registry = registry)
        setContent {
            val nav = rememberNavController()
            NavHost(
                navController = nav,
                startDestination = Seccion,
            ) {
                koreDestinations(
                    graph = Main,
                    navController = nav,
                    registry = registry,
                )
            }
        }
        onNodeWithText(text = "Protegida").assertIsDisplayed()
        runOnIdle {
            assertMismoError(
                esperado = failure,
                actual = errors.single(),
            )
        }
    }

    @Test
    fun givenFailingGuard_whenNavigating_thenFailureKeepsTheScreenAndHistory() = runComposeUiTest {
        val failure = IllegalStateException("Fallo del guard")
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        val navigation = KoreNavigation()
        val registry = registroProtegido { throw failure }
        iniciarKoin(registry = registry)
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
                    start = Inicio,
                    navController = nav,
                )
            }
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        runOnIdle {
            router.dispatch(
                source = nav,
                command = abrir(route = Seccion),
            )
        }
        waitUntil { errors.isNotEmpty() }
        val result = navigation.navigate(
            type = "seccion",
            json = "{}",
        )
        assertMismoError(
            esperado = failure,
            actual = assertIs<KoreNavigationResult.Failed>(value = result).error,
        )
        assertTrue(actual = navigation.history.value.isEmpty())
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        runOnIdle {
            assertMismoError(
                esperado = failure,
                actual = errors.single(),
            )
        }
    }

    @Test
    fun givenTextNavigation_whenInterrupted_thenDistinguishesMissingHostCycleAndCancellation() = runComposeUiTest {
        var result: GuardResult = GuardResult.Redirect(route = Seccion)
        var cancelled = false
        val navigation = KoreNavigation()
        val registry = registroProtegido {
            if (cancelled) {
                throw CancellationException("Guard cancelado")
            }
            result
        }
        iniciarKoin(registry = registry)
        assertIs<KoreNavigationResult.Failed>(
            value = navigation.navigate(
                type = "seccion",
                json = "{}",
            ),
        )
        setContent {
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) { KoreNavHost(start = Inicio) }
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        val cycle = assertIs<KoreNavigationResult.Failed>(
            value = navigation.navigate(
                type = "seccion",
                json = "{}",
            ),
        )
        assertTrue(actual = "Ciclo de redirects" in cycle.error.message.orEmpty())
        runOnIdle {
            result = GuardResult.Allow
            cancelled = true
        }
        assertFailsWith<CancellationException> {
            navigation.navigate(
                type = "seccion",
                json = "{}",
            )
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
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
                entered.complete(value = Unit)
                resume.await()
            }
            GuardResult.Allow
        }
        iniciarKoin(registry = registry)
        setContent {
            nav = rememberNavController()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) {
                KoreNavHost(
                    start = Inicio,
                    navController = nav,
                )
            }
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        assertEquals(
            expected = KoreNavigationResult.Navigated(route = Seccion),
            actual = navigation.navigate(
                type = "seccion",
                json = "{}",
            ),
        )
        onNodeWithText(text = "Protegida").assertIsDisplayed()
        val model = checkNotNull(value = navigation.activeScreen(host = MainHost)?.viewModel)
        runOnIdle {
            assertTrue(
                actual = nav.popBackStack(
                    route = Inicio,
                    inclusive = false,
                    saveState = true,
                ),
            )
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()

        runOnIdle {
            suspendGuard = true
            nav.navigate(route = Seccion) { restoreState = true }
        }
        waitUntil { entered.isCompleted }
        assertNull(actual = navigation.activeScreen(host = MainHost))
        onNodeWithText(text = "Protegida").assertDoesNotExist()

        runOnIdle { resume.complete(value = Unit) }
        onNodeWithText(text = "Protegida").assertIsDisplayed()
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
                destino<Seccion>(
                    serialName = "seccion",
                    guards = listOf(element = Pantalla::class),
                ) { BasicText(text = "Protegida") },
                destino<PanelInicio>(
                    serialName = "panel",
                    graph = GrafoPanel,
                ) { BasicText(text = "Panel") },
                destino<DetallePanel>(
                    serialName = "detalle",
                    graph = GrafoPanel,
                ) { BasicText(text = "Detalle") },
            ),
            guards = listOf(element = KoreGuardEntry(key = Pantalla::class) { Guard { decision } }),
        )
        iniciarKoin(registry = registry)
        setContent {
            main = rememberNavController()
            KoreNavigationScope(
                registry = registry,
                navigation = navigation,
            ) {
                Row {
                    KoreNavHost(
                        start = Seccion,
                        navController = main,
                    )
                    KoreNavHost(
                        start = PanelInicio,
                        host = Panel,
                    )
                }
            }
        }
        onNodeWithText(text = "Protegida").assertIsDisplayed()
        checkNotNull(value = navigation.activeScreen(host = MainHost)?.viewModel)

        runOnIdle { decision = GuardResult.Redirect(route = DetallePanel) }
        navigation.revalidate()
        onNodeWithText(text = "Detalle").assertIsDisplayed()
        onNodeWithText(text = "Protegida").assertDoesNotExist()
        runOnIdle { assertTrue(actual = main.currentBackStackEntry?.destination?.hasRoute<Seccion>() == true) }
        assertNull(actual = navigation.activeScreen(host = MainHost))
        assertEquals(
            expected = "detalle",
            actual = navigation.activeScreen(host = Panel)?.route?.type,
        )
    }

    private fun registroProtegido(check: suspend () -> GuardResult) = KoreDestinationRegistry(
        destinations = listOf(
            destino<Inicio>(serialName = "inicio") { BasicText(text = "Inicio") },
            destino<Seccion>(
                serialName = "seccion",
                guards = listOf(element = Pantalla::class),
            ) { BasicText(text = "Protegida") },
            destino<Salida>(serialName = "salida") { BasicText(text = "Salida") },
            destino<Aviso>(
                serialName = "aviso",
                kind = DestinationKind.Dialog,
            ) { BasicText(text = "Aviso") },
        ),
        guards = listOf(element = KoreGuardEntry(key = Pantalla::class) { Guard { check() } }),
    )

    /** Las corrutinas pueden copiar la excepción al recuperar la traza: se compara tipo y mensaje. */
    private fun assertMismoError(
        esperado: Throwable,
        actual: Throwable?,
    ) {
        assertEquals(
            expected = esperado::class,
            actual = actual?.let { it::class },
        )
        assertEquals(
            expected = esperado.message,
            actual = actual?.message,
        )
    }
}
