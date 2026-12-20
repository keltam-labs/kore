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
            NavHost(
                navController = rememberNavController(),
                startDestination = Inicio,
            ) {
                composable<Inicio> {
                    Stateful<Modelo> { BasicText(text = "Modelo anidado") }
                    Stateful<PanelViewModel> { BasicText(text = "Panel anidado") }
                }
            }
        }
        iniciarKoin(registry = registry) { models.add(element = it) }
        loadKoinModules(module = module { viewModel { PanelViewModel() } })
        setContent { KoreNavHost(start = Ficha(id = 1)) }

        onNodeWithText(text = "Modelo anidado").assertExists()
        onNodeWithText(text = "Panel anidado").assertExists()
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
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Inicio,
                navController = nav,
            )
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        runOnIdle { nav.apply(command = abrir(route = Ficha(id = 7))) }
        onNodeWithText(text = "7: Nueva").assertIsDisplayed()
        runOnIdle {
            nav.apply(
                command = abrir(
                    route = Ficha(
                        id = 11,
                        titulo = "Guardada",
                    ),
                ),
            )
        }
        onNodeWithText(text = "11: Guardada").assertIsDisplayed()
        runOnIdle {
            nav.apply(
                command = NavCommand.Back(
                    viewModel = "Modelo",
                    action = "cerrar",
                    result = null,
                ),
            )
        }
        onNodeWithText(text = "7: Nueva").assertIsDisplayed()
    }

    @Test
    fun givenSingleTop_whenArgumentsChange_thenReplacesViewModelAndKeepsStack() = runComposeUiTest {
        lateinit var model: Modelo
        iniciarKoin(registry = registro(onFicha = { model = it }))
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Inicio,
                navController = nav,
            )
        }
        runOnIdle { nav.apply(command = abrir(route = Ficha(id = 0))) }
        onNodeWithText(text = "0: Nueva").assertIsDisplayed()
        runOnIdle { nav.apply(command = abrir(route = Ficha(id = 1))) }
        onNodeWithText(text = "1: Nueva").assertIsDisplayed()
        val anterior = runOnIdle { model }
        val entradaAnterior = runOnIdle { nav.previousBackStackEntry }
        runOnIdle {
            nav.apply(
                command = abrir(
                    route = Ficha(id = 1),
                    options = NavOptions(singleTop = true),
                ),
            )
        }
        runOnIdle {
            assertSame(
                expected = anterior,
                actual = model,
            )
        }
        runOnIdle {
            nav.apply(
                command = abrir(
                    route = Ficha(id = 2),
                    options = NavOptions(singleTop = true),
                ),
            )
        }
        onNodeWithText(text = "2: Nueva").assertIsDisplayed()
        runOnIdle {
            assertNotSame(
                illegal = anterior,
                actual = model,
            )
            assertSame(
                expected = entradaAnterior,
                actual = nav.previousBackStackEntry,
            )
            nav.apply(
                command = NavCommand.Back(
                    viewModel = "Modelo",
                    action = "cerrar",
                    result = null,
                ),
            )
        }
        onNodeWithText(text = "0: Nueva").assertIsDisplayed()
    }

    @Test
    fun givenGeneratedDestination_whenViewModelNavigates_thenConsumesCommand() = runComposeUiTest {
        lateinit var model: Modelo
        iniciarKoin(registry = registro(onFicha = { model = it }))
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Inicio,
                navController = nav,
            )
        }
        runOnIdle { nav.apply(command = abrir(route = Ficha(id = 1))) }
        onNodeWithText(text = "1: Nueva").assertIsDisplayed()
        runOnIdle { model.abrirAviso() }
        onNodeWithText(text = "Aviso").assertIsDisplayed()
    }

    @Test
    fun givenGeneratedDestination_whenInstallingOnNavigation_thenRejectsSecondConsumer() {
        iniciarKoin(registry = registro(onFicha = { it.OnNavigation {} }))
        val error = assertFailsWith<IllegalStateException> {
            runComposeUiTest {
                setContent { KoreNavHost(start = Ficha(id = 1)) }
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
        val model = Modelo(handle = SavedStateHandle())
        val commands = mutableListOf<NavCommand>()
        setContent { model.OnNavigation { commands.add(element = it) } }
        runOnIdle { model.abrirAviso() }
        runOnIdle {
            assertEquals(
                expected = abrir(route = Aviso),
                actual = commands.single(),
            )
        }
    }

    @Test
    fun givenInitialEntry_whenGoingBack_thenKeepsStart() = runComposeUiTest {
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Inicio,
                navController = nav,
            )
        }
        runOnIdle {
            nav.apply(
                command = NavCommand.Back(
                    viewModel = "Modelo",
                    action = "cerrar",
                    result = null,
                ),
            )
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        runOnIdle { assertNull(actual = nav.previousBackStackEntry) }
    }

    @Test
    fun givenSheet_whenTappingInsideAndOutside_thenOnlyOutsideDismisses() = runComposeUiTest {
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Inicio,
                navController = nav,
            )
        }
        runOnIdle { nav.apply(command = abrir(route = Hoja)) }
        val hoja = onNodeWithText(text = "Hoja")
        runOnUiThread { hoja.performTouchInput { click() } }
        hoja.assertIsDisplayed()
        runOnUiThread {
            hoja.performTouchInput {
                click(
                    position = Offset(
                        x = center.x,
                        y = -20f,
                    ),
                )
            }
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        runOnIdle { assertTrue(actual = nav.currentDestination?.hasRoute<Inicio>() == true) }
    }

    @Test
    fun givenCustomHost_whenMixingRegisteredAndManualDestinations_thenOpensDialogAndSheet() = runComposeUiTest {
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            NavHost(
                navController = nav,
                startDestination = Inicio,
            ) {
                koreDestinations(
                    graph = Main,
                    navController = nav,
                )
                composable<Manual> { BasicText(text = "Manual") }
            }
        }
        runOnIdle { nav.apply(command = abrir(route = Manual)) }
        onNodeWithText(text = "Manual").assertIsDisplayed()
        runOnIdle { nav.apply(command = abrir(route = Aviso)) }
        onNodeWithText(text = "Aviso").assertIsDisplayed()
        runOnIdle { assertIs<DialogNavigator.Destination>(value = nav.currentDestination) }
        runOnIdle {
            nav.apply(
                command = NavCommand.Back(
                    viewModel = "Modelo",
                    action = "cerrar",
                    result = null,
                ),
            )
        }
        onNodeWithText(text = "Manual").assertIsDisplayed()
        runOnIdle { nav.apply(command = abrir(route = Hoja)) }
        onNodeWithText(text = "Hoja").assertIsDisplayed()
        runOnIdle { assertIs<DialogNavigator.Destination>(value = nav.currentDestination) }
    }

    @Test
    fun givenStack_whenApplyingNavigationOptionsAndBackCommands_thenUpdatesEntries() = runComposeUiTest {
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Inicio,
                navController = nav,
            )
        }
        runOnIdle {
            nav.apply(command = abrir(route = Ficha(id = 1)))
            nav.apply(
                command = abrir(
                    route = Ficha(id = 2),
                    options = NavOptions(singleTop = true),
                ),
            )
            assertEquals(
                expected = Ficha(id = 2),
                actual = nav.currentBackStackEntry?.toRoute<Ficha>(),
            )
            assertTrue(actual = nav.previousBackStackEntry?.destination?.hasRoute<Inicio>() == true)

            nav.apply(command = abrir(route = Seccion))
            nav.apply(
                command = abrir(
                    route = Ficha(id = 3),
                    options = NavOptions(
                        popUpTo = NavOptions.PopUpTo(
                            route = Ficha::class,
                            inclusive = true,
                        ),
                    ),
                ),
            )
            assertTrue(actual = nav.previousBackStackEntry?.destination?.hasRoute<Inicio>() == true)
            nav.apply(
                command = NavCommand.BackTo(
                    viewModel = "Modelo",
                    action = "volver",
                    route = Inicio::class,
                    inclusive = false,
                ),
            )
            assertTrue(actual = nav.currentDestination?.hasRoute<Inicio>() == true)

            nav.apply(command = abrir(route = Seccion))
            nav.apply(command = abrir(route = Ficha(id = 4)))
            nav.apply(
                command = NavCommand.BackTo(
                    viewModel = "Modelo",
                    action = "volver",
                    route = Seccion::class,
                    inclusive = true,
                ),
            )
            assertTrue(actual = nav.currentDestination?.hasRoute<Inicio>() == true)
            nav.apply(command = abrir(route = Seccion))
            nav.apply(
                command = NavCommand.ReplaceAll(
                    viewModel = "Modelo",
                    action = "reemplazar",
                    route = Ficha(id = 5),
                ),
            )
            assertEquals(
                expected = Ficha(id = 5),
                actual = nav.currentBackStackEntry?.toRoute<Ficha>(),
            )
            assertNull(actual = nav.previousBackStackEntry)
        }
    }

    @Test
    fun givenMenuEntries_whenRestoringStacks_thenKeepsBothStacks() = runComposeUiTest {
        iniciarKoin()
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Inicio,
                navController = nav,
            )
        }
        runOnIdle {
            val restore = NavOptions(restoreStack = true)
            nav.apply(command = abrir(route = Ficha(id = 3)))
            nav.apply(
                command = abrir(
                    route = Seccion,
                    options = restore,
                ),
            )
            assertTrue(actual = nav.currentDestination?.hasRoute<Seccion>() == true)
            nav.apply(command = abrir(route = Ficha(id = 9)))
            nav.apply(
                command = abrir(
                    route = Inicio,
                    options = restore,
                ),
            )
            assertEquals(
                expected = Ficha(id = 3),
                actual = nav.currentBackStackEntry?.toRoute<Ficha>(),
            )
            assertTrue(actual = nav.previousBackStackEntry?.destination?.hasRoute<Inicio>() == true)
            nav.apply(
                command = abrir(
                    route = Seccion,
                    options = restore,
                ),
            )
            assertEquals(
                expected = Ficha(id = 9),
                actual = nav.currentBackStackEntry?.toRoute<Ficha>(),
            )
            assertTrue(actual = nav.previousBackStackEntry?.destination?.hasRoute<Seccion>() == true)
            nav.apply(
                command = NavCommand.Back(
                    viewModel = "Modelo",
                    action = "volver",
                    result = null,
                ),
            )
            assertTrue(actual = nav.currentDestination?.hasRoute<Seccion>() == true)
            nav.apply(
                command = NavCommand.Back(
                    viewModel = "Modelo",
                    action = "volver",
                    result = null,
                ),
            )
            assertTrue(actual = nav.currentDestination?.hasRoute<Inicio>() == true)
        }
    }

    @Test
    fun givenTwoHosts_whenNavigatorSendsCommand_thenRouteGraphSelectsHost() = runComposeUiTest {
        lateinit var model: Modelo
        lateinit var main: NavHostController
        lateinit var panel: NavHostController
        iniciarKoin(registry = registroHosts { model = it })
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
        runOnIdle { model.abrir(route = DetallePanel) }
        onNodeWithText(text = "Detalle del panel").assertIsDisplayed()
        runOnIdle {
            assertTrue(actual = main.currentDestination?.hasRoute<Inicio>() == true)
            assertTrue(actual = panel.currentDestination?.hasRoute<DetallePanel>() == true)
        }
    }

    @Test
    fun givenCompactLayout_whenOpeningPanelRoute_thenUsesMainHost() = runComposeUiTest {
        lateinit var model: Modelo
        iniciarKoin(registry = registroHosts { model = it })
        setContent {
            CompositionLocalProvider(value = LocalKoreCompact provides true) { KoreNavHost(start = Inicio) }
        }
        runOnIdle { model.abrir(route = DetallePanel) }
        onNodeWithText(text = "Detalle del panel").assertIsDisplayed()
    }

    @Test
    fun givenTwoStacks_whenSwitchingToCompact_thenKeepsStacksAndRoutesNextCommandToMain() = runComposeUiTest {
        val compact = mutableStateOf(value = false)
        lateinit var main: NavHostController
        lateinit var panel: NavHostController
        lateinit var model: Modelo
        iniciarKoin(registry = registroHosts { model = it })
        setContent {
            main = rememberNavController()
            panel = rememberNavController()
            CompositionLocalProvider(value = LocalKoreCompact provides compact.value) {
                KoreNavigationScope {
                    Row {
                        KoreNavHost(
                            start = Inicio,
                            navController = main,
                        )
                        KoreNavHost(
                            start = PanelInicio,
                            navController = panel,
                            host = Panel,
                        )
                    }
                }
            }
        }
        runOnIdle { main.apply(command = abrir(route = Ficha(id = 3))) }
        val ficha = runOnIdle { main.currentBackStackEntry }
        val inicio = runOnIdle { main.previousBackStackEntry }
        val panelInicio = runOnIdle { panel.currentBackStackEntry }
        runOnIdle { compact.value = true }
        runOnIdle {
            assertEquals(
                expected = Ficha(id = 3),
                actual = main.currentBackStackEntry?.toRoute<Ficha>(),
            )
            assertSame(
                expected = ficha,
                actual = main.currentBackStackEntry,
            )
            assertSame(
                expected = inicio,
                actual = main.previousBackStackEntry,
            )
            assertSame(
                expected = panelInicio,
                actual = panel.currentBackStackEntry,
            )
            model.abrir(route = DetallePanel)
        }
        onNodeWithText(text = "Detalle del panel").assertIsDisplayed()
        runOnIdle {
            assertSame(
                expected = ficha,
                actual = main.previousBackStackEntry,
            )
            assertSame(
                expected = panelInicio,
                actual = panel.currentBackStackEntry,
            )
        }
    }

    @Test
    fun givenTwoMainHosts_whenViewModelNavigates_thenOnlyItsHostChanges() = runComposeUiTest {
        lateinit var first: NavHostController
        lateinit var second: NavHostController
        lateinit var model: Modelo
        iniciarKoin(
            registry = registro(onFicha = {
                if (it.route<Ficha>().id == 1) {
                    model = it
                }
            }),
        )
        setContent {
            first = rememberNavController()
            second = rememberNavController()
            Row {
                KoreNavHost(
                    start = Ficha(id = 1),
                    navController = first,
                )
                KoreNavHost(
                    start = Ficha(id = 2),
                    navController = second,
                )
            }
        }
        onNodeWithText(text = "1: Nueva").assertIsDisplayed()
        runOnIdle { model.abrir(route = Seccion) }
        onNodeWithText(text = "Sección").assertIsDisplayed()
        runOnIdle {
            assertEquals(
                expected = Ficha(id = 2),
                actual = second.currentBackStackEntry?.toRoute<Ficha>(),
            )
        }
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
            destinations = listOf(
                destino<Inicio>(
                    serialName = "inicio",
                    deepLink = "inicio",
                ) { BasicText(text = "Inicio") },
                destino<PanelInicio>(
                    serialName = "panel",
                    graph = GrafoPanel,
                    guards = listOf(element = Pantalla::class),
                ) {
                    BasicText(text = "Inicio del panel")
                },
                destino<DetallePanel>(
                    serialName = "detalle-panel",
                    graph = GrafoPanel,
                    deepLink = "detalle-panel",
                ) {
                    BasicText(text = "Detalle del panel")
                },
            ),
            guards = listOf(
                element = KoreGuardEntry(key = Pantalla::class) {
                    Guard {
                        checkingStart.complete(value = Unit)
                        allowStart.await()
                        GuardResult.Allow
                    }
                },
            ),
        )
        iniciarKoin(registry = registry)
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
                        KoreNavHost(start = Inicio)
                        panel = rememberNavController()
                        KoreNavHost(
                            start = PanelInicio,
                            navController = panel,
                            host = Panel,
                        )
                    }
                }
            }
        }

        waitUntil { checkingStart.isCompleted }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        onNodeWithText(text = "Detalle del panel").assertDoesNotExist()
        runOnIdle {
            assertTrue(actual = historyBound)
            allowStart.complete(value = Unit)
        }

        waitUntil { navigation.history.value.any { it.cause == KoreNavigationCause.DeepLink } }
        onNodeWithText(text = "Detalle del panel").assertIsDisplayed()
        runOnIdle {
            assertEquals(
                expected = DetallePanel,
                actual = panel.currentBackStackEntry?.toRoute<DetallePanel>(),
            )
            assertEquals(
                expected = PanelInicio,
                actual = panel.previousBackStackEntry?.toRoute<PanelInicio>(),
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
            "/detalle-panel"
        }
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                destino<Inicio>(serialName = "inicio") { BasicText(text = "Inicio") },
                destino<Salida>(
                    serialName = "salida",
                    deepLink = "salida",
                ) { BasicText(text = "Salida") },
                destino<DetallePanel>(
                    serialName = "detalle-panel",
                    graph = GrafoPanel,
                    deepLink = "detalle-panel",
                ) {},
            ),
        )
        iniciarKoin(registry = registry)
        val bindHistory: suspend (NavController, KoreHostRouter) -> Unit = { _, _ -> bindings++ }
        setContent {
            CompositionLocalProvider(
                LocalKoreBrowserHistoryBinder provides bindHistory,
                LocalKoreDeepLinkQueue provides deepLinks,
            ) {
                if (mounted.value) {
                    KoreNavHost(
                        start = Inicio,
                        registry = registry,
                    )
                }
            }
        }

        onNodeWithText(text = "Inicio").assertIsDisplayed()
        runOnIdle {
            assertEquals(
                expected = 1,
                actual = bindings,
            )
            assertEquals(
                expected = 1,
                actual = urlReads,
            )
            deepLinks.open(url = "/salida")
        }
        onNodeWithText(text = "Salida").assertIsDisplayed()
        runOnIdle {
            assertTrue(actual = errors.isEmpty())
            mounted.value = false
        }
        onNodeWithText(text = "Salida").assertDoesNotExist()

        runOnIdle { mounted.value = true }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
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
                    .contains(other = "no se montó"),
            )
        }
    }

    @Test
    fun givenNestedHosts_whenMountingAgain_thenOnlyOuterHostUsesBrowserHistory() = runComposeUiTest {
        val mounted = mutableStateOf(value = true)
        var initialUrl = "/fichas/42?titulo=Nota"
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
                destino<Inicio>(serialName = "inicio") { BasicText(text = "Inicio") },
                destino<Ficha>(
                    serialName = "ficha",
                    deepLink = "fichas/{id}",
                ) {
                    inner = rememberNavController()
                    KoreNavHost(
                        start = Seccion,
                        navController = inner,
                    )
                },
                destino<Seccion>(serialName = "seccion") { BasicText(text = "Host anidado") },
                destino<Salida>(serialName = "salida") { BasicText(text = "Salida anidada") },
            ),
        )
        iniciarKoin(registry = registry)
        setContent {
            CompositionLocalProvider(
                LocalKoreBrowserHistoryBinder provides bindHistory,
                LocalKoreDeepLinkQueue provides deepLinks,
            ) {
                if (mounted.value) {
                    outer = rememberNavController()
                    KoreNavHost(
                        start = Inicio,
                        navController = outer,
                        registry = registry,
                    )
                }
            }
        }

        onNodeWithText(text = "Host anidado").assertIsDisplayed()
        val firstOuter = runOnIdle {
            assertEquals(
                expected = Ficha(
                    id = 42,
                    titulo = "Nota",
                ),
                actual = outer.currentBackStackEntry?.toRoute<Ficha>(),
            )
            assertEquals(
                expected = Inicio,
                actual = outer.previousBackStackEntry?.toRoute<Inicio>(),
            )
            assertEquals(
                expected = listOf<NavController>(element = outer),
                actual = bound,
            )
            assertEquals(
                expected = 1,
                actual = urlReads,
            )
            inner.navigate(route = Salida)
            outer
        }
        onNodeWithText(text = "Salida anidada").assertIsDisplayed()
        runOnIdle {
            assertEquals(
                expected = Ficha(
                    id = 42,
                    titulo = "Nota",
                ),
                actual = firstOuter.currentBackStackEntry?.toRoute<Ficha>(),
            )
            assertEquals(
                expected = listOf<NavController>(element = firstOuter),
                actual = bound,
            )
            mounted.value = false
        }
        onNodeWithText(text = "Salida anidada").assertDoesNotExist()

        runOnIdle {
            initialUrl = "/fichas/8"
            mounted.value = true
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        runOnIdle {
            assertNotSame(
                illegal = firstOuter,
                actual = outer,
            )
            assertEquals(
                expected = Inicio,
                actual = outer.currentBackStackEntry?.toRoute<Inicio>(),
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
        val registry = registroHosts {}
        iniciarKoin(registry = registry)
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
                start = Inicio,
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
                command = abrir(route = Manual),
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
        lateinit var model: Modelo
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        iniciarKoin(registry = registroHosts { model = it })
        setContent { KoreNavHost(start = Inicio) }
        runOnIdle { model.abrir(route = DetallePanel) }
        runOnIdle {
            assertTrue(
                actual = errors
                    .single()
                    .message
                    .orEmpty()
                    .contains(other = "no está montado"),
            )
            model.abrir(route = Seccion)
        }
        onNodeWithText(text = "Sección").assertIsDisplayed()
    }

    @Test
    fun givenStartOnAnotherHost_whenMounting_thenRejectsStart() {
        iniciarKoin(registry = registroHosts {})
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
        assertTrue(actual = error.message.orEmpty().contains(other = "no pertenece al host"))
    }

    @Test
    fun givenShellViewModel_whenChangingMenuEntry_thenRestoresStack() = runComposeUiTest {
        iniciarKoin(
            registry = KoreDestinationRegistry(
                destinations = listOf(
                    destino<Inicio>(
                        serialName = "inicio",
                        graph = ConMarco,
                    ) { BasicText(text = "Inicio") },
                    destino<Seccion>(
                        serialName = "seccion",
                        graph = ConMarco,
                    ) { BasicText(text = "Sección") },
                ),
                shells = listOf(
                    element = KoreShellEntry(key = Marco::class) { content ->
                        val menu = koinViewModel<Modelo>()
                        menu.NavigateWithKore()
                        Row {
                            BasicText(
                                text = "Abrir sección",
                                modifier = Modifier.clickable {
                                    menu.abrir(
                                        route = Seccion,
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
        setContent { KoreNavHost(start = Inicio) }

        onNodeWithText(text = "Inicio").assertIsDisplayed()
        // Ejecuta el onClick en el hilo de UI con el dispatcher no confinado de runComposeUiTest.
        onNodeWithText(text = "Abrir sección").performSemanticsAction(key = SemanticsActions.OnClick)
        onNodeWithText(text = "Sección").assertIsDisplayed()
        onNodeWithText(text = "Inicio").assertDoesNotExist()
    }

    @Test
    fun givenCustomHost_whenNavigating_thenReusesShellUntilNoShell() = runComposeUiTest {
        lateinit var nav: NavHostController
        var shells = 0
        var hosts = 0
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                destino<Inicio>(
                    serialName = "inicio",
                    graph = ConMarco,
                ) { BasicText(text = "Inicio") },
                destino<Seccion>(
                    serialName = "seccion",
                    graph = ConMarco,
                ) { BasicText(text = "Sección") },
                destino<Manual>(
                    serialName = "fuera",
                    graph = ConMarco,
                    shell = null,
                ) { BasicText(text = "Fuera") },
            ),
            shells = listOf(
                element = KoreShellEntry(key = Marco::class) { content ->
                    val instance = remember { ++shells }
                    Row {
                        BasicText(text = "Shell $instance")
                        content()
                    }
                },
            ),
        )
        iniciarKoin(registry = registry)
        setContent {
            nav = rememberNavController()
            KoreShellHost(navController = nav) {
                val instance = remember { ++hosts }
                BasicText(text = "Host $instance")
                NavHost(
                    navController = nav,
                    startDestination = Inicio,
                ) {
                    koreDestinations(
                        graph = ConMarco,
                        navController = nav,
                        registry = registry,
                    )
                }
            }
        }
        onNodeWithText(text = "Shell 1").assertIsDisplayed()
        runOnIdle { nav.apply(command = abrir(route = Seccion)) }
        onNodeWithText(text = "Sección").assertIsDisplayed()
        onNodeWithText(text = "Shell 1").assertIsDisplayed()
        runOnIdle { nav.apply(command = abrir(route = Manual)) }
        onNodeWithText(text = "Fuera").assertIsDisplayed()
        onNodeWithText(text = "Shell 1").assertDoesNotExist()
        onNodeWithText(text = "Host 1").assertIsDisplayed()
        runOnIdle { nav.popBackStack() }
        onNodeWithText(text = "Sección").assertIsDisplayed()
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
                destino<Inicio>(
                    serialName = "inicio",
                    graph = ConMarco,
                ) { BasicText(text = "Inicio") },
                destino<Aviso>(
                    serialName = "aviso",
                    kind = DestinationKind.Dialog,
                    graph = ConTransicion,
                ) { BasicText(text = "Aviso") },
                destino<Hoja>(
                    serialName = "hoja",
                    kind = DestinationKind.BottomSheet,
                    graph = ConTransicion,
                ) { BasicText(text = "Hoja") },
            ),
            shells = listOf(
                element = KoreShellEntry(key = Marco::class) { content ->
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
        iniciarKoin(registry = registry)
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Inicio,
                navController = nav,
            )
        }
        onNodeWithText(text = "Shell 1").assertIsDisplayed()
        runOnIdle { nav.apply(command = abrir(route = Aviso)) }
        onNodeWithText(text = "Aviso").assertIsDisplayed()
        onNodeWithText(text = "Shell 1").assertExists()
        runOnIdle { nav.apply(command = abrir(route = Hoja)) }
        onNodeWithText(text = "Hoja").assertIsDisplayed()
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
        iniciarKoin(
            registry = KoreDestinationRegistry(
                destinations = listOf(
                    destino<Inicio>(serialName = "inicio") { BasicText(text = "Inicio") },
                    destino<Seccion>(
                        serialName = "seccion",
                        graph = ConTransicion,
                    ) { BasicText(text = "Sección") },
                    destino<Manual>(
                        serialName = "pantalla",
                        graph = ConTransicion,
                        transition = AnimacionPantalla::class,
                    ) { BasicText(text = "Pantalla") },
                    destino<Ficha>(serialName = "ficha") { BasicText(text = "Ficha") },
                ),
                transitions = listOf(
                    KoreTransitionEntry(
                        key = AnimacionGrafo::class,
                        transition = transition(label = "grafo"),
                    ),
                    KoreTransitionEntry(
                        key = AnimacionPantalla::class,
                        transition = transition(label = "pantalla"),
                    ),
                ),
            ),
        )
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Inicio,
                navController = nav,
                transition = transition(label = "host"),
            )
        }

        fun comprobar(
            route: Any,
            text: String,
            expected: String,
        ) {
            runOnIdle {
                events.clear()
                nav.apply(command = abrir(route = route))
            }
            onNodeWithText(text = text).assertIsDisplayed()
            runOnIdle {
                assertEquals(
                    expected = setOf(element = expected),
                    actual = events,
                )
            }
        }
        comprobar(
            route = Seccion,
            text = "Sección",
            expected = "grafo",
        )
        comprobar(
            route = Manual,
            text = "Pantalla",
            expected = "pantalla",
        )
        comprobar(
            route = Ficha(id = 1),
            text = "Ficha",
            expected = "host",
        )
    }

    private fun registroHosts(onInicio: (Modelo) -> Unit) = KoreDestinationRegistry(
        destinations = listOf(
            destino<Inicio>(serialName = "inicio") {
                onInicio(modeloDeEntrada())
                BasicText(text = "Inicio")
            },
            destino<Ficha>(serialName = "ficha") {
                onInicio(modeloDeEntrada())
                BasicText(text = "Ficha")
            },
            destino<Seccion>(serialName = "seccion") { BasicText(text = "Sección") },
            destino<PanelInicio>(
                serialName = "panel",
                graph = GrafoPanel,
            ) { BasicText(text = "Panel") },
            destino<DetallePanel>(
                serialName = "detalle-panel",
                graph = GrafoPanel,
            ) { BasicText(text = "Detalle del panel") },
        ),
    )

    @Serializable internal data object Manual

    private object AnimacionGrafo : KoreTransitionKey

    private object AnimacionPantalla : KoreTransitionKey

    private object ConTransicion : KoreGraph(transition = AnimacionGrafo)
}
