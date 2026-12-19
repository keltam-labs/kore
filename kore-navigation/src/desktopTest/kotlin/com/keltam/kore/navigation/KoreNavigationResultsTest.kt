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
    fun cerrarKoin() = cerrarNavegacion()

    @Test
    @OptIn(KoreInternalApi::class)
    fun givenBackResult_whenDelivering_thenPreservesOrderAndReportsIncompatibleIntent() = runComposeUiTest {
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        val received = mutableListOf<Intent>()
        lateinit var receiver: Modelo
        lateinit var nav: NavHostController
        val registry = KoreDestinationRegistry(
            destinations = listOf(
                destino<Inicio>(serialName = "inicio") {
                    receiver = modeloDeEntrada()
                    BasicText(text = "Inicio")
                },
                destino<Seccion>(serialName = "seccion") { BasicText(text = "Sección") },
            ),
        )
        iniciarKoin(registry = registry) { model ->
            model.bindKoreIntents(
                decoder = null,
                acceptsResult = { it is Intent },
            ) {
                assertTrue(actual = nav.currentDestination?.hasRoute<Inicio>() == true)
                received.add(element = it)
            }
        }
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Inicio,
                navController = nav,
            )
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        runOnIdle { nav.apply(command = abrir(route = Seccion)) }
        onNodeWithText(text = "Sección").assertIsDisplayed()
        runOnIdle {
            nav.apply(
                command = NavCommand.Back(
                    viewModel = "Productor",
                    action = "cerrar",
                    result = Intent.Recibido,
                ),
            )
            receiver.execUiIntent(intent = Intent.Posterior)
        }
        waitUntil { received.size == 2 }
        runOnIdle {
            assertEquals(
                expected = listOf(Intent.Recibido, Intent.Posterior),
                actual = received,
            )
            nav.apply(command = abrir(route = Seccion))
        }
        onNodeWithText(text = "Sección").assertIsDisplayed()
        runOnIdle {
            nav.apply(
                command = NavCommand.Back(
                    viewModel = "Productor",
                    action = "cerrar",
                    result = Unit,
                ),
            )
            assertTrue(actual = "Productor.cerrar" in errors.single().message.orEmpty())
        }
    }

    @Test
    fun givenPendingResult_whenReceiverComposes_thenDeliversResult() = runComposeUiTest {
        val received = mutableListOf<Intent>()
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(element = it) }
        iniciarKoin(registry = registro()) { model ->
            bindResults(
                model = model,
                received = received,
            )
        }
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(
                start = Inicio,
                navController = nav,
            )
        }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        runOnIdle {
            nav.navigate(route = Seccion)
            nav.navigate(route = Ficha(id = 1))
            nav.apply(
                command = NavCommand.Back(
                    viewModel = "Productor",
                    action = "cerrar",
                    result = Intent.Recibido,
                ),
            )
            assertTrue(actual = errors.isEmpty())
            assertTrue(actual = received.isEmpty())
        }
        waitUntil { received.isNotEmpty() }
        onNodeWithText(text = "Sección").assertIsDisplayed()
        runOnIdle {
            assertEquals(
                expected = listOf<Intent>(element = Intent.Recibido),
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
                destino<Seccion>(
                    serialName = "seccion",
                    guards = listOf(element = Pantalla::class),
                ) { BasicText(text = "Protegida") },
                destino<Inicio>(serialName = "inicio") {
                    navigate = LocalKoreNavigation.current
                    BasicText(text = "Inicio")
                },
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
        iniciarKoin(registry = registry) { model ->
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
                        start = Seccion,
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
        onNodeWithText(text = "Protegida").assertIsDisplayed()
        runOnIdle { main.navigate(route = Inicio) }
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        runOnIdle {
            decision = GuardResult.Redirect(route = DetallePanel)
            navigate(
                NavCommand.Back(
                    viewModel = "Productor",
                    action = "cerrar",
                    result = Intent.Recibido,
                ),
            )
        }
        onNodeWithText(text = "Detalle").assertIsDisplayed()
        onNodeWithText(text = "Inicio").assertIsDisplayed()
        runOnIdle {
            assertNull(actual = panel.previousBackStackEntry)
            assertTrue(actual = main.previousBackStackEntry?.destination?.hasRoute<Seccion>() == true)
            assertTrue(actual = "descartó el resultado" in errors.single().message.orEmpty())
            assertTrue(actual = received.isEmpty())
        }
    }

    @OptIn(KoreInternalApi::class)
    private fun bindResults(
        model: Modelo,
        received: MutableList<Intent>,
    ) {
        model.bindKoreIntents(
            decoder = null,
            acceptsResult = { it is Intent },
        ) { received.add(element = it) }
    }
}
