package com.gucodero.kore.sample.app

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Duration
import org.koin.core.context.startKoin
import org.koin.core.context.stopKoin

/**
 * La app entera, como corre: Koin con el registro que genera Kore, el servidor de mentira sin demora y las dos
 * pantallas. Los ViewModels viven en el hilo principal de verdad, así que cada paso espera a que la UI muestre su
 * resultado.
 */
@OptIn(ExperimentalTestApi::class)
class AppTest {

    @BeforeTest
    fun setUp() {
        startKoin { modules(AppKore().koinModules + serverModule(FakeServer(latency = Duration.ZERO))) }
    }

    @AfterTest
    fun tearDown() {
        stopKoin()
    }

    @Test
    fun givenApp_whenUsingNotesAndAbout_thenEveryFlowWorks() = runComposeUiTest {
        setContent { App() }

        // Carga: OnInit envía la inicialización y la lista llega del servidor.
        awaitText("Comprar pan")
        awaitText("Pagar la luz")

        // Agregar: la nota aparece y el snackbar avisa.
        onNode(hasSetTextAction() and hasText("Nueva nota")).performTextInput("Regar las plantas")
        onNodeWithText("Agregar").performClick()
        awaitText("Nota agregada: Regar las plantas")
        awaitText("Regar las plantas")

        // Repetida: el diálogo global muestra el aviso del caso de uso.
        onNode(hasSetTextAction() and hasText("Nueva nota")).performTextInput("  comprar pan  ")
        onNodeWithText("Agregar").performClick()
        awaitText("Ya hay una nota «comprar pan»")
        onNodeWithText("Entendido").performClick()
        awaitGone("Ya hay una nota «comprar pan»")

        // Borrar: pide confirmación en un diálogo.
        onAllNodesWithText("Borrar")[0].performClick()
        awaitText("¿Borrar la nota?")
        // El botón del diálogo es el último «Borrar»: los de las tarjetas siguen debajo.
        onAllNodesWithText("Borrar").let { it[it.fetchSemanticsNodes().size - 1] }.performClick()
        awaitGone("¿Borrar la nota?")
        awaitGone("Comprar pan")

        // Acerca de: el efecto navega, la otra instancia de Ktorfit responde, y reiniciar avisa a la pantalla de notas.
        onNodeWithText("Acerca de").performClick()
        awaitText("Servidor de prueba · 3 notas")
        onNodeWithText("Reiniciar las notas").performClick()
        awaitText("Notas reiniciadas")
        onNodeWithText("← Volver").performClick()
        awaitText("Comprar pan")
        awaitGone("Regar las plantas")
    }

    private fun ComposeUiTest.awaitText(text: String) =
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.awaitGone(text: String) =
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }
}
