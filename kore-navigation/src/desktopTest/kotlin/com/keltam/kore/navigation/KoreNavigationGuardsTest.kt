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
            listOf(
                destino<Inicio>(
                    "inicio",
                    graph = Protegido,
                    guards = listOf(Pantalla::class, Grafo::class),
                ) {
                    assertEquals(listOf("grafo", "pantalla"), checks)
                    BasicText("Inicio")
                },
            ),
            guards = listOf(
                KoreGuardEntry(Grafo::class) {
                    Guard {
                        checks.add("grafo")
                        GuardResult.Allow
                    }
                },
                KoreGuardEntry(Pantalla::class) {
                    Guard {
                        checks.add("pantalla")
                        GuardResult.Allow
                    }
                },
            ),
        )
        iniciarKoin(registry)
        setContent { KoreNavHost(Inicio) }
        onNodeWithText("Inicio").assertIsDisplayed()
    }

    @Test
    fun givenSuspendedGuards_whenNavigatingByText_thenRedirectClearsStack() = runComposeUiTest {
        val gate = CompletableDeferred<Unit>()
        val entered = CompletableDeferred<Unit>()
        val results = mutableListOf<KoreNavigationResult>()
        var redirectChecks = 0
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Inicio>("inicio") { BasicText("Inicio") },
                destino<Ficha>("ficha") { BasicText("Ficha") },
                destino<Seccion>(
                    "seccion",
                    graph = Protegido,
                ) { BasicText("Protegido") },
                destino<Salida>(
                    "salida",
                    guards = listOf(Pantalla::class),
                ) { BasicText("Salida") },
            ),
            guards = listOf(
                KoreGuardEntry(Grafo::class) {
                    Guard {
                        entered.complete(Unit)
                        withContext(Dispatchers.Default) { gate.await() }
                        GuardResult.Redirect(Salida)
                    }
                },
                KoreGuardEntry(Pantalla::class) {
                    Guard {
                        redirectChecks++
                        GuardResult.Allow
                    }
                },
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
    fun givenActiveEntry_whenRevalidating_thenDetectsRedirectCycle() = runComposeUiTest {
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        val navigation = KoreNavigation()
        var redirect: GuardResult = GuardResult.Allow
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Inicio>(
                    "inicio",
                    graph = Protegido,
                ) { BasicText("Inicio") },
                destino<Salida>(
                    "salida",
                    guards = listOf(Pantalla::class),
                ) { BasicText("Salida") },
            ),
            guards = listOf(
                KoreGuardEntry(Grafo::class) {
                    Guard {
                        if (redirect != GuardResult.Allow) {
                            navigation.revalidate()
                        }
                        redirect
                    }
                },
                KoreGuardEntry(Pantalla::class) {
                    Guard {
                        GuardResult.Allow
                    }
                },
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
    fun givenCustomNavHost_whenInstallingDestinations_thenChecksScreenGuard() = runComposeUiTest {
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
    fun givenDialog_whenDismissed_thenRevalidatesUnderlyingScreen() = runComposeUiTest {
        var decision: GuardResult = GuardResult.Allow
        var checks = 0
        val registry = registroProtegido {
            checks++
            decision
        }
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
    fun givenAuthorizedScreen_whenRestoringDialog_thenKeepsScreenVisible() = runComposeUiTest {
        var checks = 0
        val registry = registroProtegido {
            checks++
            GuardResult.Allow
        }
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
        assertEquals(
            "salida",
            navigation.history.value
                .single()
                .to.type,
        )
    }

    @Test
    fun givenStartRedirect_whenMounting_thenUsesSiblingHost() = runComposeUiTest {
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Seccion>(
                    "seccion",
                    guards = listOf(Pantalla::class),
                ) { BasicText("Protegida") },
                destino<PanelInicio>(
                    "panel",
                    graph = GrafoPanel,
                ) { BasicText("Panel") },
                destino<DetallePanel>(
                    "detalle",
                    graph = GrafoPanel,
                ) { BasicText("Detalle") },
            ),
            guards = listOf(KoreGuardEntry(Pantalla::class) { Guard { GuardResult.Redirect(DetallePanel) } }),
        )
        iniciarKoin(registry)
        setContent {
            KoreNavigationScope(registry) {
                Row {
                    KoreNavHost(Seccion)
                    KoreNavHost(
                        PanelInicio,
                        host = Panel,
                    )
                }
            }
        }
        onNodeWithText("Detalle").assertIsDisplayed()
        onNodeWithText("Panel").assertDoesNotExist()
        onNodeWithText("Protegida").assertDoesNotExist()
    }

    @Test
    fun givenFailingStartGuard_whenMounting_thenReportsFailureAndShowsStart() = runComposeUiTest {
        val failure = IllegalStateException("Fallo del guard inicial")
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        iniciarKoin(registroProtegido { throw failure })
        setContent { KoreNavHost(Seccion) }
        onNodeWithText("Protegida").assertIsDisplayed()
        runOnIdle { assertMismoError(failure, errors.single()) }
    }

    @Test
    fun givenCustomHost_whenStartGuardFails_thenShowsStart() = runComposeUiTest {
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
    fun givenTextNavigation_whenInterrupted_thenDistinguishesMissingHostCycleAndCancellation() = runComposeUiTest {
        var result: GuardResult = GuardResult.Redirect(Seccion)
        var cancelled = false
        val navigation = KoreNavigation()
        val registry = registroProtegido {
            if (cancelled) {
                throw CancellationException("Guard cancelado")
            }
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
        runOnIdle {
            assertTrue(
                nav.popBackStack(
                    Inicio,
                    inclusive = false,
                    saveState = true,
                ),
            )
        }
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
                destino<Seccion>(
                    "seccion",
                    guards = listOf(Pantalla::class),
                ) { BasicText("Protegida") },
                destino<PanelInicio>(
                    "panel",
                    graph = GrafoPanel,
                ) { BasicText("Panel") },
                destino<DetallePanel>(
                    "detalle",
                    graph = GrafoPanel,
                ) { BasicText("Detalle") },
            ),
            guards = listOf(KoreGuardEntry(Pantalla::class) { Guard { decision } }),
        )
        iniciarKoin(registry)
        setContent {
            main = rememberNavController()
            KoreNavigationScope(registry, navigation) {
                Row {
                    KoreNavHost(Seccion, main)
                    KoreNavHost(
                        PanelInicio,
                        host = Panel,
                    )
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
            destino<Seccion>(
                "seccion",
                guards = listOf(Pantalla::class),
            ) { BasicText("Protegida") },
            destino<Salida>("salida") { BasicText("Salida") },
            destino<Aviso>("aviso", DestinationKind.Dialog) { BasicText("Aviso") },
        ),
        guards = listOf(KoreGuardEntry(Pantalla::class) { Guard { check() } }),
    )

    /** Las corrutinas pueden copiar la excepción al recuperar la traza: se compara tipo y mensaje. */
    private fun assertMismoError(
        esperado: Throwable,
        actual: Throwable?,
    ) {
        assertEquals(esperado::class, actual?.let { it::class })
        assertEquals(esperado.message, actual?.message)
    }
}
