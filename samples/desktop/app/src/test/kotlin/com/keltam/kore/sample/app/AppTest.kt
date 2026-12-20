package com.keltam.kore.sample.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.keltam.kore.driver.KoreDriver
import com.keltam.kore.sample.about.AboutTags
import com.keltam.kore.sample.about.AboutViewModel
import com.keltam.kore.sample.about.ServerInfoTags
import com.keltam.kore.sample.notes.NotesTags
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
            assertNotNull(actual = koin.getOrNull<HttpClient>())
            assertNotNull(actual = koin.getOrNull<NotesRepository>())
            assertNotNull(actual = koin.getOrNull<AddNoteUC>())

            // Compose entrega este parámetro al crear un ViewModel. Aquí lo damos al pedirlo directamente.
            koin.get<NotesViewModel> { parametersOf(SavedStateHandle()) }.viewModelScope.cancel()
            koin.get<AboutViewModel> { parametersOf(SavedStateHandle()) }.viewModelScope.cancel()
        }
    }

    @Test
    fun givenNotesScreen_whenQueriedAndOperatedThroughDriver_thenExposesIntentsAndAddsNote() = runComposeUiTest {
        val koin = startApp()
        setContent { App() }
        awaitText(text = "Comprar pan")

        val driver = koin.get<KoreDriver>()
        val screen = driver
            .screens()
            .getValue(key = "screens")
            .jsonArray
            .single()
            .jsonObject
        assertEquals(
            expected = JsonPrimitive(value = "com.keltam.kore.navigation.MainHost"),
            actual = screen["host"],
        )
        assertEquals(
            expected = JsonPrimitive(value = true),
            actual = screen["stateAvailable"],
        )
        val notes = screen
            .getValue(key = "state")
            .jsonObject
            .getValue(key = "notes")
            .jsonObject
        assertEquals(
            expected = JsonPrimitive(value = "success"),
            actual = notes["variant"],
        )
        assertEquals(
            expected = JsonPrimitive(value = "Comprar pan"),
            actual = notes
                .getValue(key = "data")
                .jsonArray
                .first()
                .jsonObject["text"],
        )
        assertTrue(actual = screen.containsKey(key = "stateShape"))
        assertTrue(
            actual = screen.getValue(key = "intents").jsonArray.any {
                it.jsonObject["type"] == JsonPrimitive(value = "update-draft")
            },
        )
        val edit = driver.dispatch(
            type = "update-draft",
            json = """{"text":"Nota vía driver"}""",
        )
        assertNull(actual = edit.error)
        awaitText(text = "Nota vía driver")
        val added = driver
            .call(
                name = "kore_dispatch",
                argumentsJson = """{"type":"com.keltam.kore.sample.notes.NotesUiIntent.Add","json":{"text":"Nota vía driver"},"screen":${screen.getValue(
                    key = "screen",
                )}}""",
            ).jsonObject
        assertNull(actual = added["error"])
        awaitText(text = "Nota agregada: Nota vía driver")
    }

    @Test
    fun givenNotesAndAbout_whenNavigatingBetweenScreens_thenPreservesBothFlows() = runComposeUiTest {
        startApp()
        setContent { App() }

        // Carga: OnInit envía la inicialización y la lista llega del servidor.
        awaitText(text = "Comprar pan")
        awaitText(text = "Pagar la luz")

        // Agregar: la nota aparece y el snackbar avisa.
        onNodeWithTag(testTag = NotesTags.DRAFT).performTextInput(text = "Regar las plantas")
        onNodeWithTag(testTag = NotesTags.ADD).performClick()
        awaitText(text = "Nota agregada: Regar las plantas")
        awaitText(text = "Regar las plantas")

        // Repetida: el diálogo global muestra el aviso del caso de uso.
        onNodeWithTag(testTag = NotesTags.DRAFT).performTextInput(text = "  comprar pan  ")
        onNodeWithTag(testTag = NotesTags.ADD).performClick()
        awaitText(text = "Ya hay una nota «comprar pan»")
        onNodeWithTag(testTag = AppTags.DISMISS).performClick()
        awaitGone(text = "Ya hay una nota «comprar pan»")

        // Borrar: pide confirmación en un diálogo.
        onNodeWithTag(testTag = NotesTags.delete(id = 1)).performClick()
        awaitText(text = "¿Borrar la nota?")
        onNodeWithTag(testTag = NotesTags.CONFIRM).performClick()
        awaitGone(text = "¿Borrar la nota?")
        awaitGone(text = "Comprar pan")

        // Acerca de: el Navigator abre el destino y reiniciar avisa a la pantalla de notas.
        onNodeWithTag(testTag = AppTags.ABOUT).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Servidor de prueba · 3 notas")
        onNodeWithTag(testTag = AboutTags.RESET).performClick()
        awaitText(text = "Notas reiniciadas")
        onNodeWithTag(testTag = AboutTags.BACK).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Comprar pan")
        awaitGone(text = "Regar las plantas")
    }

    @Test
    fun givenPendingReset_whenReturningToNotesBeforeCompletion_thenUpdatesNotes() = runComposeUiTest {
        val resetRequested = CompletableDeferred<Unit>()
        val allowReset = CompletableDeferred<Unit>()
        val server = FakeServer(latency = Duration.ZERO) {
            resetRequested.complete(value = Unit)
            allowReset.await()
        }
        startApp(server = server)
        try {
            setContent { App() }
            awaitText(text = "Comprar pan")
            onNodeWithTag(testTag = NotesTags.DRAFT).performTextInput(text = "Regar las plantas")
            onNodeWithTag(testTag = NotesTags.ADD).performClick()
            awaitText(text = "Regar las plantas")

            onNodeWithTag(testTag = AppTags.ABOUT).performSemanticsAction(key = SemanticsActions.OnClick)
            awaitText(text = "Servidor de prueba · 4 notas")
            onNodeWithTag(testTag = AboutTags.RESET).performClick()
            waitUntil(timeoutMillis = 5_000) { resetRequested.isCompleted }
            onNodeWithTag(testTag = AboutTags.BACK).performSemanticsAction(key = SemanticsActions.OnClick)
            awaitGone(text = "Reiniciar las notas")
            awaitText(text = "Regar las plantas")

            allowReset.complete(value = Unit)
            awaitGone(text = "Regar las plantas")
            awaitText(text = "Comprar pan")
        } finally {
            allowReset.complete(value = Unit)
        }
    }

    @Test
    fun givenSidebar_whenSwitchingSections_thenRestoresEachSubpage() = runComposeUiTest {
        startApp()
        setContent { App() }

        onNodeWithTag(testTag = NotesTags.HELP).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Ayuda de notas")
        onNodeWithTag(testTag = AppTags.ABOUT).performSemanticsAction(key = SemanticsActions.OnClick)
        onNodeWithTag(testTag = AboutTags.DETAILS).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Servidor del ejemplo")

        onNodeWithTag(testTag = AppTags.HOME).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Ayuda de notas")
        onNodeWithTag(testTag = AppTags.ABOUT).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Servidor del ejemplo")
        onNodeWithTag(testTag = ServerInfoTags.BACK).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Detalles del servidor")
        onNodeWithTag(testTag = AboutTags.BACK).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Ayuda")
    }

    @Test
    fun givenAboutDetail_whenMarkingAsRead_thenReturnsResultToAbout() = runComposeUiTest {
        startApp()
        setContent { App() }
        awaitText(text = "Acerca de")
        onNodeWithTag(testTag = AppTags.ABOUT).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Detalles del servidor")
        onNodeWithTag(testTag = AboutTags.DETAILS).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Marcar como leído")
        onNodeWithTag(testTag = ServerInfoTags.CONFIRM).performSemanticsAction(key = SemanticsActions.OnClick)
        awaitText(text = "Detalles del servidor leídos")
    }

    private fun ComposeUiTest.awaitGone(text: String) =
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(text = text).fetchSemanticsNodes().isEmpty() }
}
