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
        UncaughtIntentErrors.install { errors.add(it) }
        val received = mutableListOf<Intent>()
        lateinit var receiver: Modelo
        lateinit var nav: NavHostController
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Inicio>("inicio") {
                    receiver = modeloDeEntrada()
                    BasicText("Inicio")
                },
                destino<Seccion>("seccion") { BasicText("Sección") },
            ),
        )
        iniciarKoin(registry) { model ->
            model.bindKoreIntents(null, { it is Intent }) {
                assertTrue(nav.currentDestination?.hasRoute<Inicio>() == true)
                received.add(it)
            }
        }
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle { nav.apply(abrir(Seccion)) }
        onNodeWithText("Sección").assertIsDisplayed()
        runOnIdle {
            nav.apply(NavCommand.Back("Productor", "cerrar", Intent.Recibido))
            receiver.execUiIntent(Intent.Posterior)
        }
        waitUntil { received.size == 2 }
        runOnIdle {
            assertEquals(listOf(Intent.Recibido, Intent.Posterior), received)
            nav.apply(abrir(Seccion))
        }
        onNodeWithText("Sección").assertIsDisplayed()
        runOnIdle {
            nav.apply(NavCommand.Back("Productor", "cerrar", Unit))
            assertTrue("Productor.cerrar" in errors.single().message.orEmpty())
        }
    }

    @Test
    fun givenPendingResult_whenReceiverComposes_thenDeliversResult() = runComposeUiTest {
        val received = mutableListOf<Intent>()
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        iniciarKoin(registro()) { model -> bindResults(model, received) }
        lateinit var nav: NavHostController
        setContent {
            nav = rememberNavController()
            KoreNavHost(Inicio, nav)
        }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle {
            nav.navigate(Seccion)
            nav.navigate(Ficha(1))
            nav.apply(NavCommand.Back("Productor", "cerrar", Intent.Recibido))
            assertTrue(errors.isEmpty())
            assertTrue(received.isEmpty())
        }
        waitUntil { received.isNotEmpty() }
        onNodeWithText("Sección").assertIsDisplayed()
        runOnIdle {
            assertEquals(listOf<Intent>(Intent.Recibido), received)
            assertTrue(errors.isEmpty())
        }
    }

    @Test
    fun givenBackWithResult_whenGuardRedirects_thenReportsDiscardedResultAndUsesFinalHost() = runComposeUiTest {
        val received = mutableListOf<Intent>()
        val errors = mutableListOf<Throwable>()
        UncaughtIntentErrors.install { errors.add(it) }
        var decision: GuardResult = GuardResult.Allow
        lateinit var navigate: (NavCommand) -> Unit
        val registry = KoreDestinationRegistry(
            listOf(
                destino<Seccion>(
                    "seccion",
                    guards = listOf(Pantalla::class),
                ) { BasicText("Protegida") },
                destino<Inicio>("inicio") {
                    navigate = LocalKoreNavigation.current
                    BasicText("Inicio")
                },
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
        iniciarKoin(registry) { model -> bindResults(model, received) }
        lateinit var main: NavHostController
        lateinit var panel: NavHostController
        setContent {
            main = rememberNavController()
            panel = rememberNavController()
            KoreNavigationScope(registry) {
                Row {
                    KoreNavHost(Seccion, main)
                    KoreNavHost(
                        PanelInicio,
                        panel,
                        host = Panel,
                    )
                }
            }
        }
        onNodeWithText("Protegida").assertIsDisplayed()
        runOnIdle { main.navigate(Inicio) }
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle {
            decision = GuardResult.Redirect(DetallePanel)
            navigate(NavCommand.Back("Productor", "cerrar", Intent.Recibido))
        }
        onNodeWithText("Detalle").assertIsDisplayed()
        onNodeWithText("Inicio").assertIsDisplayed()
        runOnIdle {
            assertNull(panel.previousBackStackEntry)
            assertTrue(main.previousBackStackEntry?.destination?.hasRoute<Seccion>() == true)
            assertTrue("descartó el resultado" in errors.single().message.orEmpty())
            assertTrue(received.isEmpty())
        }
    }

    @OptIn(KoreInternalApi::class)
    private fun bindResults(
        model: Modelo,
        received: MutableList<Intent>,
    ) {
        model.bindKoreIntents(null, { it is Intent }) { received.add(it) }
    }
}
