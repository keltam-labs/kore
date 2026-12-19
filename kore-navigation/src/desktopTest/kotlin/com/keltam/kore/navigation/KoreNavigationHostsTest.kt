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
    fun cerrarKoin() = cerrarNavegacion()

    private class PanelViewModel : ViewModel()

    @Test
    fun givenNestedNavHost_whenRequestingSameAndDifferentTypes_thenUsesItsOwnEntry() = runComposeUiTest {
        val models = mutableListOf<Modelo>()
        val registry = registro {
            // El NavHost recibe el local del padre, pero tiene su propio ViewModelStoreOwner.
            NavHost(rememberNavController(), Inicio) {
                composable<Inicio> {
                    Stateful<Modelo> { BasicText("Modelo anidado") }
                    Stateful<PanelViewModel> { BasicText("Panel anidado") }
                }
            }
        }
        iniciarKoin(registry) { models.add(it) }
        loadKoinModules(module { viewModel { PanelViewModel() } })
        setContent { KoreNavHost(Ficha(1)) }

        onNodeWithText("Modelo anidado").assertExists()
        onNodeWithText("Panel anidado").assertExists()
        runOnIdle {
            assertEquals(2, models.size)
            assertNotSame(models[0], models[1])
        }
    }

    @Test
    fun givenHost_whenOpeningRoutes_thenViewModelReadsArgumentsAndDefaults() = runComposeUiTest {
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
    fun givenSingleTop_whenArgumentsChange_thenReplacesViewModelAndKeepsStack() = runComposeUiTest {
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
    fun givenGeneratedDestination_whenViewModelNavigates_thenConsumesCommand() = runComposeUiTest {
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
    fun givenGeneratedDestination_whenInstallingOnNavigation_thenRejectsSecondConsumer() {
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
    fun givenStandaloneViewModel_whenUsingOnNavigation_thenConsumesCommands() = runComposeUiTest {
        val model = Modelo(SavedStateHandle())
        val commands = mutableListOf<NavCommand>()
        setContent { model.OnNavigation { commands.add(it) } }
        runOnIdle { model.abrirAviso() }
        runOnIdle { assertEquals(abrir(Aviso), commands.single()) }
    }

    @Test
    fun givenInitialEntry_whenGoingBack_thenKeepsStart() = runComposeUiTest {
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
    fun givenSheet_whenTappingInsideAndOutside_thenOnlyOutsideDismisses() = runComposeUiTest {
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
    fun givenCustomHost_whenMixingRegisteredAndManualDestinations_thenOpensDialogAndSheet() = runComposeUiTest {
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
    fun givenStack_whenApplyingNavigationOptionsAndBackCommands_thenUpdatesEntries() = runComposeUiTest {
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
            nav.apply(
                NavCommand.BackTo(
                    "Modelo",
                    "volver",
                    Inicio::class,
                    inclusive = false,
                ),
            )
            assertTrue(nav.currentDestination?.hasRoute<Inicio>() == true)

            nav.apply(abrir(Seccion))
            nav.apply(abrir(Ficha(4)))
            nav.apply(
                NavCommand.BackTo(
                    "Modelo",
                    "volver",
                    Seccion::class,
                    inclusive = true,
                ),
            )
            assertTrue(nav.currentDestination?.hasRoute<Inicio>() == true)
            nav.apply(abrir(Seccion))
            nav.apply(NavCommand.ReplaceAll("Modelo", "reemplazar", Ficha(5)))
            assertEquals(Ficha(5), nav.currentBackStackEntry?.toRoute<Ficha>())
            assertNull(nav.previousBackStackEntry)
        }
    }

    @Test
    fun givenMenuEntries_whenRestoringStacks_thenKeepsBothStacks() = runComposeUiTest {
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
    fun givenTwoHosts_whenNavigatorSendsCommand_thenRouteGraphSelectsHost() = runComposeUiTest {
        lateinit var model: Modelo
        lateinit var main: NavHostController
        lateinit var panel: NavHostController
        iniciarKoin(registroHosts { model = it })
        setContent {
            main = rememberNavController()
            panel = rememberNavController()
            KoreNavigationScope {
                Row {
                    KoreNavHost(
                        start = Inicio,
                        navController = main,
                    )
                    KoreNavHost(
                        host = Panel,
                        start = PanelInicio,
                        navController = panel,
                    )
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
    fun givenCompactLayout_whenOpeningPanelRoute_thenUsesMainHost() = runComposeUiTest {
        lateinit var model: Modelo
        iniciarKoin(registroHosts { model = it })
        setContent {
            CompositionLocalProvider(LocalKoreCompact provides true) { KoreNavHost(start = Inicio) }
        }
        runOnIdle { model.abrir(DetallePanel) }
        onNodeWithText("Detalle del panel").assertIsDisplayed()
    }

    @Test
    fun givenTwoStacks_whenSwitchingToCompact_thenKeepsStacksAndRoutesNextCommandToMain() = runComposeUiTest {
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
                        KoreNavHost(
                            PanelInicio,
                            panel,
                            host = Panel,
                        )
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
    fun givenTwoMainHosts_whenViewModelNavigates_thenOnlyItsHostChanges() = runComposeUiTest {
        lateinit var first: NavHostController
        lateinit var second: NavHostController
        lateinit var model: Modelo
        iniciarKoin(
            registro(onFicha = {
                if (it.route<Ficha>().id == 1) {
                    model = it
                }
            }),
        )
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
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Inicio>(
                    "inicio",
                    deepLink = "inicio",
                ) { BasicText("Inicio") },
                destino<PanelInicio>(
                    "panel",
                    graph = GrafoPanel,
                    guards = listOf(Pantalla::class),
                ) {
                    BasicText("Inicio del panel")
                },
                destino<DetallePanel>(
                    "detalle-panel",
                    graph = GrafoPanel,
                    deepLink = "detalle-panel",
                ) {
                    BasicText("Detalle del panel")
                },
            ),
            guards = listOf(
                KoreGuardEntry(Pantalla::class) {
                    Guard {
                        checkingStart.complete(Unit)
                        allowStart.await()
                        GuardResult.Allow
                    }
                },
            ),
        )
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
                        KoreNavHost(
                            PanelInicio,
                            panel,
                            host = Panel,
                        )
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
            assertEquals(
                Panel,
                navigation.history.value
                    .single { it.cause == KoreNavigationCause.DeepLink }
                    .host,
            )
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
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Inicio>("inicio") { BasicText("Inicio") },
                destino<Salida>(
                    "salida",
                    deepLink = "salida",
                ) { BasicText("Salida") },
                destino<DetallePanel>(
                    "detalle-panel",
                    graph = GrafoPanel,
                    deepLink = "detalle-panel",
                ) {},
            ),
        )
        iniciarKoin(registry)
        val bindHistory: suspend (NavController, KoreHostRouter) -> Unit = { _, _ -> bindings++ }
        setContent {
            CompositionLocalProvider(
                LocalKoreBrowserHistoryBinder provides bindHistory,
                LocalKoreDeepLinkQueue provides deepLinks,
            ) {
                if (mounted.value) {
                    KoreNavHost(
                        Inicio,
                        registry = registry,
                    )
                }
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
            assertTrue(
                errors
                    .single()
                    .message
                    .orEmpty()
                    .contains("no se montó"),
            )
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
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Inicio>("inicio") { BasicText("Inicio") },
                destino<Ficha>(
                    "ficha",
                    deepLink = "fichas/{id}",
                ) {
                    inner = rememberNavController()
                    KoreNavHost(Seccion, inner)
                },
                destino<Seccion>("seccion") { BasicText("Host anidado") },
                destino<Salida>("salida") { BasicText("Salida anidada") },
            ),
        )
        iniciarKoin(registry)
        setContent {
            CompositionLocalProvider(
                LocalKoreBrowserHistoryBinder provides bindHistory,
                LocalKoreDeepLinkQueue provides deepLinks,
            ) {
                if (mounted.value) {
                    outer = rememberNavController()
                    KoreNavHost(
                        Inicio,
                        outer,
                        registry = registry,
                    )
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
    fun givenInvalidCommand_whenControllerFails_thenRouterReportsError() = runComposeUiTest {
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
    fun givenMissingHost_whenNavigating_thenReportsErrorAndAcceptsNextCommand() = runComposeUiTest {
        lateinit var model: Modelo
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        iniciarKoin(registroHosts { model = it })
        setContent { KoreNavHost(start = Inicio) }
        runOnIdle { model.abrir(DetallePanel) }
        runOnIdle {
            assertTrue(
                errors
                    .single()
                    .message
                    .orEmpty()
                    .contains("no está montado"),
            )
            model.abrir(Seccion)
        }
        onNodeWithText("Sección").assertIsDisplayed()
    }

    @Test
    fun givenStartOnAnotherHost_whenMounting_thenRejectsStart() {
        iniciarKoin(registroHosts {})
        val error = assertFailsWith<IllegalArgumentException> {
            runComposeUiTest {
                setContent {
                    KoreNavHost(
                        start = Inicio,
                        host = Panel,
                    )
                }
                waitForIdle()
            }
        }
        assertTrue(error.message.orEmpty().contains("no pertenece al host"))
    }

    @Test
    fun givenShellViewModel_whenChangingMenuEntry_thenRestoresStack() = runComposeUiTest {
        iniciarKoin(
            KoreDestinationRegistry(
                listOf(
                    destino<Inicio>(
                        "inicio",
                        graph = ConMarco,
                    ) { BasicText("Inicio") },
                    destino<Seccion>(
                        "seccion",
                        graph = ConMarco,
                    ) { BasicText("Sección") },
                ),
                shells = listOf(
                    KoreShellEntry(Marco::class) { content ->
                        val menu = koinViewModel<Modelo>()
                        menu.NavigateWithKore()
                        Row {
                            BasicText(
                                "Abrir sección",
                                Modifier.clickable {
                                    menu.abrir(
                                        Seccion,
                                        restaurarPila = true,
                                    )
                                },
                            )
                            content()
                        }
                    },
                ),
            ),
        )
        setContent { KoreNavHost(Inicio) }

        onNodeWithText("Inicio").assertIsDisplayed()
        // Ejecuta el onClick en el hilo de UI con el dispatcher no confinado de runComposeUiTest.
        onNodeWithText("Abrir sección").performSemanticsAction(SemanticsActions.OnClick)
        onNodeWithText("Sección").assertIsDisplayed()
        onNodeWithText("Inicio").assertDoesNotExist()
    }

    @Test
    fun givenCustomHost_whenNavigating_thenReusesShellUntilNoShell() = runComposeUiTest {
        lateinit var nav: NavHostController
        var shells = 0
        var hosts = 0
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Inicio>(
                    "inicio",
                    graph = ConMarco,
                ) { BasicText("Inicio") },
                destino<Seccion>(
                    "seccion",
                    graph = ConMarco,
                ) { BasicText("Sección") },
                destino<Manual>(
                    "fuera",
                    graph = ConMarco,
                    shell = null,
                ) { BasicText("Fuera") },
            ),
            shells = listOf(
                KoreShellEntry(Marco::class) { content ->
                    val instance = remember { ++shells }
                    Row {
                        BasicText("Shell $instance")
                        content()
                    }
                },
            ),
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
    fun givenAnotherGraph_whenShowingDialogAndSheet_thenKeepsShellInstance() = runComposeUiTest {
        lateinit var nav: NavHostController
        var shells = 0
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Inicio>(
                    "inicio",
                    graph = ConMarco,
                ) { BasicText("Inicio") },
                destino<Aviso>("aviso", DestinationKind.Dialog, ConTransicion) { BasicText("Aviso") },
                destino<Hoja>("hoja", DestinationKind.BottomSheet, ConTransicion) { BasicText("Hoja") },
            ),
            shells = listOf(
                KoreShellEntry(Marco::class) { content ->
                    val instance = remember { ++shells }
                    Row {
                        BasicText("Shell $instance")
                        content()
                    }
                },
            ),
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
    fun givenMultipleTransitions_whenNavigating_thenPrefersScreenOverGraphAndHost() = runComposeUiTest {
        val events = mutableSetOf<String>()

        fun transition(label: String) = object : NavTransition {
            override fun AnimatedContentTransitionScope<NavBackStackEntry>.enter(): EnterTransition {
                events += label
                return EnterTransition.None
            }
        }
        iniciarKoin(
            KoreDestinationRegistry(
                listOf(
                    destino<Inicio>("inicio") { BasicText("Inicio") },
                    destino<Seccion>(
                        "seccion",
                        graph = ConTransicion,
                    ) { BasicText("Sección") },
                    destino<Manual>(
                        "pantalla",
                        graph = ConTransicion,
                        transition = AnimacionPantalla::class,
                    ) { BasicText("Pantalla") },
                    destino<Ficha>("ficha") { BasicText("Ficha") },
                ),
                transitions = listOf(
                    KoreTransitionEntry(AnimacionGrafo::class, transition("grafo")),
                    KoreTransitionEntry(AnimacionPantalla::class, transition("pantalla")),
                ),
            ),
        )
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Inicio,
                navController = nav,
                transition = transition("host"),
            )
        }

        fun comprobar(
            route: Any,
            text: String,
            expected: String,
        ) {
            runOnIdle {
                events.clear()
                nav.apply(abrir(route))
            }
            onNodeWithText(text).assertIsDisplayed()
            runOnIdle { assertEquals(setOf(expected), events) }
        }
        comprobar(Seccion, "Sección", "grafo")
        comprobar(Manual, "Pantalla", "pantalla")
        comprobar(Ficha(1), "Ficha", "host")
    }

    private fun registroHosts(onInicio: (Modelo) -> Unit) = KoreDestinationRegistry(
        listOf(
            destino<Inicio>("inicio") {
                onInicio(modeloDeEntrada())
                BasicText("Inicio")
            },
            destino<Ficha>("ficha") {
                onInicio(modeloDeEntrada())
                BasicText("Ficha")
            },
            destino<Seccion>("seccion") { BasicText("Sección") },
            destino<PanelInicio>(
                "panel",
                graph = GrafoPanel,
            ) { BasicText("Panel") },
            destino<DetallePanel>(
                "detalle-panel",
                graph = GrafoPanel,
            ) { BasicText("Detalle del panel") },
        ),
    )

    @Serializable internal data object Manual

    private object AnimacionGrafo : KoreTransitionKey

    private object AnimacionPantalla : KoreTransitionKey

    private object ConTransicion : KoreGraph(transition = AnimacionGrafo)
}
