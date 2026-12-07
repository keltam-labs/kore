package com.gucodero.kore.sample.app

import androidx.compose.runtime.SideEffect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.gucodero.kore.KoreIntentDecodingException
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.UncaughtIntentErrors
import com.gucodero.kore.sample.about.AboutViewModel
import com.gucodero.kore.sample.notes.NotesViewModel
import com.gucodero.kore.sample.notes.data.NotesRemoteDS
import com.gucodero.kore.sample.notes.domain.AddNoteUC
import com.gucodero.kore.sample.notes.domain.NotesRepository
import io.ktor.client.HttpClient
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.koin.compose.viewmodel.koinViewModel
import org.koin.core.Koin
import org.koin.core.context.stopKoin
import org.koin.core.parameter.parametersOf

/**
 * La app entera, como corre: Koin con el registro que genera Kore, el servidor de mentira con demora controlada y las dos
 * pantallas. Los ViewModels viven en el hilo principal de verdad, así que cada paso espera a que la UI muestre su
 * resultado.
 */
@OptIn(ExperimentalTestApi::class)
class AppTest {

    private lateinit var koin: Koin

    private fun startApp(server: FakeServer = FakeServer(latency = Duration.ZERO)) {
        koin = startKore { modules(serverModule(server)) }.koin
    }

    @AfterTest
    fun tearDown() {
        UncaughtIntentErrors.uninstall()
        stopKoin()
    }

    @Test
    fun givenDiscoveredModules_whenResolvingDependencies_thenBothFeaturesAndNetworkAreLoaded() = runComposeUiTest {
        startApp()
        runOnUiThread {
            assertNotNull(koin.getOrNull<HttpClient>())
            assertNotNull(koin.getOrNull<NotesRemoteDS>())
            assertNotNull(koin.getOrNull<NotesRepository>())
            assertNotNull(koin.getOrNull<AddNoteUC>())

            // Compose entrega este parámetro al crear un ViewModel. Aquí lo damos al pedirlo directamente.
            koin.get<NotesViewModel> { parametersOf(SavedStateHandle()) }.viewModelScope.cancel()
            koin.get<AboutViewModel> { parametersOf(SavedStateHandle()) }.viewModelScope.cancel()
        }
    }

    @Test
    fun givenNotesSpec_whenDispatchingSerializedIntents_thenTheGeneratedBindingRunsTheirActions() = runComposeUiTest {
        startApp()
        val spec = Json.parseToJsonElement(koreSpec).jsonObject
        val notesModel = spec.getValue("modules").jsonArray
            .flatMap { it.jsonObject.getValue("viewModels").jsonArray }
            .map { it.jsonObject }
            .single { it.getValue("name").jsonPrimitive.content == "com.gucodero.kore.sample.notes.NotesViewModel" }
        assertEquals(true, notesModel.getValue("dispatchable").jsonPrimitive.boolean)
        val stateFields = notesModel.getValue("uiState").jsonObject.getValue("fields").jsonArray
            .map { it.jsonObject.getValue("name").jsonPrimitive.content }
        assertTrue("visibleNotes" !in stateFields)
        val intents = notesModel.getValue("intents").jsonArray.map { it.jsonObject }
        fun typeOf(intent: String): String = intents
            .single { it.getValue("name").jsonPrimitive.content.endsWith(".$intent") }
            .getValue("type").jsonPrimitive.content

        val errors = mutableListOf<Throwable>()
        runOnUiThread { UncaughtIntentErrors.install { errors += it } }
        lateinit var bridgeViewModel: KoreViewModel<*, *, *>
        setContent {
            // App y el puente piden la misma instancia al ViewModelStore de Compose.
            val viewModel = koinViewModel<NotesViewModel>()
            SideEffect { bridgeViewModel = viewModel }
            App()
        }
        awaitText("Comprar pan")

        bridgeViewModel.dispatch(typeOf("UpdateDraft"), """{"text":"Nota vía spec"}""")
        awaitText("Nota vía spec")
        bridgeViewModel.dispatch(typeOf("Add"), "{}")
        awaitText("Nota agregada: Nota vía spec")

        bridgeViewModel.dispatch("desconocido", "{}")
        bridgeViewModel.dispatch(typeOf("UpdateDraft"), "{")
        waitUntil(timeoutMillis = 5_000) { runOnUiThread { errors.size == 2 } }
        runOnUiThread {
            val types = errors.map { assertIs<KoreIntentDecodingException>(it).type }.toSet()
            assertEquals(setOf("desconocido", "update-draft"), types)
        }
    }

    @Test
    fun givenApp_whenUsingNotesAndAbout_thenEveryFlowWorks() = runComposeUiTest {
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

        // Acerca de: el efecto navega, la otra instancia de Ktorfit responde, y reiniciar avisa a la pantalla de notas.
        onNodeWithText("Acerca de").performClick()
        awaitText("Servidor de prueba · 3 notas")
        onNodeWithText("Reiniciar las notas").performClick()
        awaitText("Notas reiniciadas")
        onNodeWithText("← Volver").performClick()
        awaitText("Comprar pan")
        awaitGone("Regar las plantas")
    }

    @Test
    fun givenPendingReset_whenReturningToNotes_thenNotesReloadAfterReset() = runComposeUiTest {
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

            onNodeWithText("Acerca de").performClick()
            awaitText("Servidor de prueba · 4 notas")
            onNodeWithText("Reiniciar las notas").performClick()
            waitUntil(timeoutMillis = 5_000) { resetRequested.isCompleted }
            onNodeWithText("← Volver").performClick()
            awaitGone("Reiniciar las notas")
            awaitText("Regar las plantas")

            allowReset.complete(Unit)
            awaitGone("Regar las plantas")
            awaitText("Comprar pan")
        } finally {
            allowReset.complete(Unit)
        }
    }

    private fun ComposeUiTest.awaitText(text: String) =
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.awaitGone(text: String) =
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }
}
