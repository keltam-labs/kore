package com.keltam.kore.sample.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.keltam.kore.driver.KoreDriver
import com.keltam.kore.sample.about.AboutViewModel
import com.keltam.kore.sample.notes.NotesViewModel
import com.keltam.kore.sample.notes.domain.AddNoteUC
import com.keltam.kore.sample.notes.domain.NotesRepository
import io.ktor.client.HttpClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.koin.core.parameter.parametersOf
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

/**
 * La app entera, como corre: Koin con el registro que genera Kore, el servidor de mentira con demora controlada y las dos
 * pantallas. Los ViewModels viven en el hilo principal de verdad, así que cada paso espera a que la UI muestre su
 * resultado.
 */
@OptIn(ExperimentalTestApi::class)
class AppTest {
    @AfterTest
    fun tearDown() = stopApp()

    @Test
    fun givenDiscoveredRegistries_whenStartingApp_thenLoadsFeaturesAndNetwork() = runComposeUiTest {
        val koin = startApp()
        runOnUiThread {
            assertNotNull(koin.getOrNull<HttpClient>())
            assertNotNull(koin.getOrNull<NotesRepository>())
            assertNotNull(koin.getOrNull<AddNoteUC>())

            // Compose entrega este parámetro al crear un ViewModel. Aquí lo damos al pedirlo directamente.
            koin.get<NotesViewModel> { parametersOf(SavedStateHandle()) }.viewModelScope.cancel()
            koin.get<AboutViewModel> { parametersOf(SavedStateHandle()) }.viewModelScope.cancel()
        }
    }

    @Test
    fun givenNotesScreen_whenQueriedAndOperatedThroughDriver_thenExposesIntentsAndAddsNote() = runComposeUiTest {
        val koin = startApp()
        setContent { App() }
        awaitText("Comprar pan")

        val driver = koin.get<KoreDriver>()
        val screen = driver
            .screens()
            .getValue("screens")
            .jsonArray
            .single()
            .jsonObject
        assertEquals(JsonPrimitive("com.keltam.kore.navigation.MainHost"), screen["host"])
        assertEquals(JsonPrimitive(true), screen["stateAvailable"])
        val notes = screen
            .getValue("state")
            .jsonObject
            .getValue("notes")
            .jsonObject
        assertEquals(JsonPrimitive("success"), notes["variant"])
        assertEquals(
            JsonPrimitive("Comprar pan"),
            notes
                .getValue("data")
                .jsonArray
                .first()
                .jsonObject["text"],
        )
        assertTrue(screen.containsKey("stateShape"))
        assertTrue(
            screen.getValue("intents").jsonArray.any {
                it.jsonObject["type"] == JsonPrimitive("update-draft")
            },
        )
        val edit = driver.dispatch("update-draft", """{"text":"Nota vía driver"}""")
        assertNull(edit.error)
        awaitText("Nota vía driver")
        val added = driver
            .call(
                "kore_dispatch",
                """{"type":"com.keltam.kore.sample.notes.NotesUiIntent.Add","json":{"text":"Nota vía driver"},"screen":${screen.getValue(
                    "screen",
                )}}""",
            ).jsonObject
        assertNull(added["error"])
        awaitText("Nota agregada: Nota vía driver")
    }

    @Test
    fun givenNotesAndAbout_whenNavigatingBetweenScreens_thenPreservesBothFlows() = runComposeUiTest {
        startApp()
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

        // Acerca de: el Navigator abre el destino y reiniciar avisa a la pantalla de notas.
        onNodeWithText("Acerca de").performSemanticsAction(SemanticsActions.OnClick)
        awaitText("Servidor de prueba · 3 notas")
        onNodeWithText("Reiniciar las notas").performClick()
        awaitText("Notas reiniciadas")
        onNodeWithText("← Volver").performSemanticsAction(SemanticsActions.OnClick)
        awaitText("Comprar pan")
        awaitGone("Regar las plantas")
    }

    @Test
    fun givenPendingReset_whenReturningToNotesBeforeCompletion_thenUpdatesNotes() = runComposeUiTest {
        val resetRequested = CompletableDeferred<Unit>()
        val allowReset = CompletableDeferred<Unit>()
        val server = FakeServer(latency = Duration.ZERO) {
            resetRequested.complete(Unit)
            allowReset.await()
        }
        startApp(server)
        try {
            setContent { App() }
            awaitText("Comprar pan")
            onNode(hasSetTextAction() and hasText("Nueva nota")).performTextInput("Regar las plantas")
            onNodeWithText("Agregar").performClick()
            awaitText("Regar las plantas")

            onNodeWithText("Acerca de").performSemanticsAction(SemanticsActions.OnClick)
            awaitText("Servidor de prueba · 4 notas")
            onNodeWithText("Reiniciar las notas").performClick()
            waitUntil(timeoutMillis = 5_000) { resetRequested.isCompleted }
            onNodeWithText("← Volver").performSemanticsAction(SemanticsActions.OnClick)
            awaitGone("Reiniciar las notas")
            awaitText("Regar las plantas")

            allowReset.complete(Unit)
            awaitGone("Regar las plantas")
            awaitText("Comprar pan")
        } finally {
            allowReset.complete(Unit)
        }
    }

    @Test
    fun givenSidebar_whenSwitchingSections_thenRestoresEachSubpage() = runComposeUiTest {
        startApp()
        setContent { App() }

        onNodeWithText("Ayuda").performSemanticsAction(SemanticsActions.OnClick)
        awaitText("Ayuda de notas")
        onNodeWithText("Acerca de").performSemanticsAction(SemanticsActions.OnClick)
        onNodeWithText("Detalles del servidor").performSemanticsAction(SemanticsActions.OnClick)
        awaitText("Servidor del ejemplo")

        onNodeWithText("Inicio").performSemanticsAction(SemanticsActions.OnClick)
        awaitText("Ayuda de notas")
        onNodeWithText("Acerca de").performSemanticsAction(SemanticsActions.OnClick)
        awaitText("Servidor del ejemplo")
        onNodeWithText("← Volver").performSemanticsAction(SemanticsActions.OnClick)
        awaitText("Detalles del servidor")
        onNodeWithText("← Volver").performSemanticsAction(SemanticsActions.OnClick)
        awaitText("Ayuda")
    }

    @Test
    fun givenAboutDetail_whenMarkingAsRead_thenReturnsResultToAbout() = runComposeUiTest {
        startApp()
        setContent { App() }
        awaitText("Acerca de")
        onNodeWithText("Acerca de").performSemanticsAction(SemanticsActions.OnClick)
        awaitText("Detalles del servidor")
        onNodeWithText("Detalles del servidor").performSemanticsAction(SemanticsActions.OnClick)
        awaitText("Marcar como leído")
        onNodeWithText("Marcar como leído").performSemanticsAction(SemanticsActions.OnClick)
        awaitText("Detalles del servidor leídos")
    }

    private fun ComposeUiTest.awaitGone(text: String) =
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }
}
