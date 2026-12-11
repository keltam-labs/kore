package com.gucodero.kore.sample.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.click
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.gucodero.kore.KoreIntentDecodingException
import com.gucodero.kore.KoreIntentValidationException
import com.gucodero.kore.KoreViewModel
import com.gucodero.kore.UncaughtIntentErrors
import com.gucodero.kore.agent.ui.AgentChatConfig
import com.gucodero.kore.agent.ui.AgentChatItem
import com.gucodero.kore.agent.ui.AgentChatViewModel
import com.gucodero.kore.agent.ui.agentChatViewModel
import com.gucodero.kore.agent.ui.rememberAgentChatOwner
import com.gucodero.kore.driver.KoreDriver
import com.gucodero.kore.sample.about.AboutViewModel
import com.gucodero.kore.sample.notes.NotesViewModel
import com.gucodero.kore.sample.notes.domain.AddNoteUC
import com.gucodero.kore.sample.notes.domain.NotesRepository
import com.gucodero.kore.output.getOrNull
import io.ktor.client.HttpClient
import java.io.File
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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
    private val chatConfig = AgentChatConfig(voiceEnabled = false)

    private fun startApp(server: FakeServer = FakeServer(latency = Duration.ZERO)) {
        koin = startKore { modules(serverModule(server), notesChatModule(FakeNotesLlm(), chatConfig)) }.koin
    }

    @AfterTest
    fun tearDown() {
        UncaughtIntentErrors.uninstall()
        stopKoin()
    }

    @Test
    fun `carga las dos features y la red desde los registros descubiertos`() = runComposeUiTest {
        startApp()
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
    fun `despacha intents serializados al ViewModel de la entrada de Notas`() = runComposeUiTest {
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
        fun intentNamed(name: String) = intents.single { it.getValue("name").jsonPrimitive.content.endsWith(".$name") }
        fun typeOf(intent: String): String = intentNamed(intent).getValue("type").jsonPrimitive.content

        val schema = Json.parseToJsonElement(File(System.getProperty("kore.spec.schema")).readText()).jsonObject
        val schemaDefinition = schema.getValue("\$defs").jsonObject.getValue("inputSchema").jsonObject
        intents.forEach { validateInputSchema(schemaDefinition, it.getValue("inputSchema").jsonObject) }
        val draftSchema = intentNamed("UpdateDraft").getValue("inputSchema").jsonObject
        val text = draftSchema.getValue("properties").jsonObject.getValue("text").jsonObject
        assertEquals(JsonPrimitive("Texto de la nueva nota"), text["description"])
        assertEquals(JsonPrimitive(1), text["minLength"])
        assertEquals(JsonPrimitive(500), text["maxLength"])
        val detailSchema = intentNamed("ShowDetail").getValue("inputSchema").jsonObject
        val noteRef = detailSchema.getValue("properties").jsonObject.getValue("note").jsonObject
            .getValue("\$ref").jsonPrimitive.content
        val note = detailSchema.getValue("\$defs").jsonObject.getValue(noteRef.removePrefix("#/\$defs/")).jsonObject
        val noteFields = note.getValue("properties").jsonObject
        assertEquals(JsonPrimitive("integer"), noteFields.getValue("id").jsonObject["type"])
        assertEquals(JsonPrimitive("string"), noteFields.getValue("text").jsonObject["type"])

        val errors = mutableListOf<Throwable>()
        runOnUiThread { UncaughtIntentErrors.install { errors += it } }
        lateinit var bridgeViewModel: KoreViewModel<*, *, *>
        setContent {
            val navController = rememberNavController()
            App(navController)
            navController.currentBackStackEntryAsState().value?.let { entry ->
                // El puente comparte el ViewModel del destino.
                val viewModel = koinViewModel<NotesViewModel>(viewModelStoreOwner = entry)
                SideEffect { bridgeViewModel = viewModel }
            }
        }
        awaitText("Comprar pan")

        bridgeViewModel.dispatch(typeOf("UpdateDraft"), """{"text":"Nota vía spec"}""")
        awaitText("Nota vía spec")
        bridgeViewModel.dispatch(typeOf("Add"), """{"text":"Nota vía spec"}""")
        awaitText("Nota agregada: Nota vía spec")

        bridgeViewModel.dispatch("desconocido", "{}")
        bridgeViewModel.dispatch(typeOf("UpdateDraft"), "{")
        waitUntil(timeoutMillis = 5_000) { runOnUiThread { errors.size == 2 } }
        runOnUiThread {
            val types = errors.map { assertIs<KoreIntentDecodingException>(it).type }.toSet()
            assertEquals(setOf("desconocido", "update-draft"), types)
            errors.clear()
        }

        bridgeViewModel.dispatch(typeOf("UpdateDraft"), """{"text":"   "}""")
        waitUntil(timeoutMillis = 5_000) { runOnUiThread { errors.size == 1 } }
        runOnUiThread {
            val failure = assertIs<KoreIntentValidationException>(errors.single())
            assertEquals("update-draft", failure.type)
            val violation = failure.violations.single()
            assertEquals("/text", violation.field)
            assertEquals("notBlank", violation.rule)
            assertEquals("", (bridgeViewModel as NotesViewModel).uiState.draft)
        }
    }

    @Test
    fun givenNotesScreen_whenQueriedAndOperatedThroughDriver_thenExposesIntentsAndAddsNote() = runComposeUiTest {
        startApp()
        setContent { App() }
        awaitText("Comprar pan")

        val driver = koin.get<KoreDriver>()
        val screen = driver.screens().getValue("screens").jsonArray.single().jsonObject
        assertEquals(JsonPrimitive("com.gucodero.kore.navigation.MainHost"), screen["host"])
        assertEquals(JsonPrimitive(true), screen["stateAvailable"])
        val notes = screen.getValue("state").jsonObject.getValue("notes").jsonObject
        assertEquals(JsonPrimitive("success"), notes["variant"])
        assertEquals(JsonPrimitive("Comprar pan"), notes.getValue("data").jsonArray.first().jsonObject["text"])
        assertTrue(screen.containsKey("stateShape"))
        assertTrue(screen.getValue("intents").jsonArray.any {
            it.jsonObject["type"] == JsonPrimitive("update-draft")
        })
        val edit = driver.dispatch("update-draft", """{"text":"Nota vía driver"}""")
        assertNull(edit.error)
        awaitText("Nota vía driver")
        val added = driver.call("kore_dispatch", """{"type":"com.gucodero.kore.sample.notes.NotesUiIntent.Add","json":{"text":"Nota vía driver"},"screen":${screen.getValue("screen")}}""").jsonObject
        assertNull(added["error"])
        awaitText("Nota agregada: Nota vía driver")
    }

    @Test
    fun `el chat con estilo permite pulsar una nota fuera del panel`() =
        assertNotesClickableWithChat(custom = false)

    @Test
    fun `el chat personalizado permite pulsar una nota fuera del panel`() =
        assertNotesClickableWithChat(custom = true)

    private fun assertNotesClickableWithChat(custom: Boolean) = runComposeUiTest {
        startApp()
        setContent {
            Box(Modifier.size(720.dp, 640.dp)) {
                App {
                    if (custom) CustomNotesChat() else StyledNotesChat()
                }
            }
        }
        awaitText("Asistente de Notas")
        awaitText("Comprar pan")

        // Toca el texto dentro de la tarjeta, en la parte que queda a la izquierda del panel.
        onNodeWithText("Comprar pan", useUnmergedTree = true).performTouchInput {
            click(Offset(5f, center.y))
        }
        awaitText("Nota 1")
    }

    @Test
    fun `el chat consulta y aplica solo los cambios aprobados`() = runComposeUiTest {
        startApp()
        lateinit var chat: AgentChatViewModel
        setContent {
            App {
                val model = agentChatViewModel(rememberAgentChatOwner())
                SideEffect { chat = model }
                StyledNotesChat(model)
            }
        }
        awaitText("Comprar pan")

        sendChat("Consulta las notas.")
        awaitText("3 notas")
        waitUntil(timeoutMillis = 5_000) { runOnUiThread { !chat.uiState.running } }
        sendChat("añade compras")
        awaitText("Añade una nota · text: \"compras\"")
        val draft = koin.get<KoreDriver>().dispatch("update-draft", """{"text":"Otro borrador"}""")
        assertNull(draft.error)
        onNodeWithText("Aprobar").performClick()
        awaitText("Nota añadida: compras")
        val stored = assertNotNull(koin.get<NotesRepository>().notes().getOrNull())
        assertTrue(stored.any { it.text == "compras" })
        assertTrue(stored.none { it.text == "Otro borrador" })
        assertTrue(notesResource().getValue("data").jsonArray.any {
            it.jsonObject["text"] == JsonPrimitive("compras")
        })

        waitUntil(timeoutMillis = 5_000) { runOnUiThread { !chat.uiState.running } }
        sendChat("Añade: Rechazada")
        awaitText("Aprobar")
        onNodeWithText("Rechazar").performClick()
        awaitText("Una operación quedó sin completar.")
        assertTrue(notesResource().getValue("data").jsonArray.none {
            it.jsonObject["text"] == JsonPrimitive("Rechazada")
        })
    }

    @Test
    fun `el chat informa qué borrados se aplicaron y cuáles se rechazaron`() = runComposeUiTest {
        startApp()
        lateinit var chat: AgentChatViewModel
        setContent {
            App {
                val model = agentChatViewModel(rememberAgentChatOwner())
                SideEffect { chat = model }
                StyledNotesChat(model)
            }
        }
        awaitText("Comprar pan")

        sendChat("Limpia las notas")
        for (text in listOf("Comprar pan", "Llamar a Ana", "Pagar la luz")) {
            awaitText("Aprobar")
            val approval = runOnUiThread { assertNotNull(chat.uiState.pendingApproval) }
            val note = approval.call.input.getValue("json").jsonObject.getValue("note").jsonObject
            assertEquals(JsonPrimitive(text), note["text"])
            assertEquals("Borra la nota confirmada · note: $note", approval.description)
            awaitText(approval.description)
            val decision = if (approval.description.contains("Llamar a Ana")) "Rechazar" else "Aprobar"
            if (text == "Pagar la luz") onNodeWithText(decision).performClick()
            else decideAndAwaitNextApproval(chat, decision)
        }
        awaitText("Borrada: Pagar la luz")

        val reply = runOnUiThread {
            chat.uiState.items.filterIsInstance<AgentChatItem.Assistant>().last().text
        }
        assertEquals(
            listOf("Borrada: Comprar pan", "Borrado rechazado: Llamar a Ana", "Borrada: Pagar la luz"),
            reply.split("\n\n"),
        )
        assertEquals(
            listOf("Llamar a Ana"),
            notesResource().getValue("data").jsonArray.map { it.jsonObject.getValue("text").jsonPrimitive.content },
        )
    }

    @Test
    fun `el chat conserva una nota multilínea al guardarla y volver a cargarla`() = runComposeUiTest {
        startApp()
        setContent { App { StyledNotesChat() } }
        awaitText("Comprar pan")

        val text = "Primera línea | detalle\nSegunda línea"
        sendChat("Añade: $text")
        awaitText("Aprobar")
        onNodeWithText("Aprobar").performClick()
        // La respuesta pasa por Markdown y reparte las líneas en nodos distintos: el contenido exacto lo comprueba el repositorio.
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithText("Nota añadida: Primera línea", substring = true).fetchSemanticsNodes().isNotEmpty()
        }

        val stored = assertNotNull(koin.get<NotesRepository>().notes().getOrNull())
        assertEquals(4, stored.size)
        assertEquals(text, stored.single { it.id == 4 }.text)
    }

    @Test
    fun `kore_screen publica el error de Notas sin la excepción`() = runComposeUiTest {
        startApp(FakeServer(latency = Duration.ZERO, failNotesLoad = true))
        setContent { App { StyledNotesChat() } }
        awaitText("Reintentar")
        val notes = notesResource()
        assertEquals(JsonPrimitive("error"), notes["variant"])
        assertEquals(JsonPrimitive("No se pudieron cargar las notas"), notes["message"])
        assertEquals(JsonNull, notes["data"])
        assertEquals(setOf("variant", "data", "message"), notes.keys)

        sendChat("Consulta las notas")
        awaitText("Error de carga: No se pudieron cargar las notas")
    }

    private suspend fun notesResource(): JsonObject {
        val screen = koin.get<KoreDriver>().call("kore_screen", "{}").jsonObject
            .getValue("screens").jsonArray.singleOrNull()?.jsonObject
        val state = screen?.get("state") as? JsonObject
        return state?.get("notes") as? JsonObject ?: JsonObject(emptyMap())
    }

    private fun ComposeUiTest.decideAndAwaitNextApproval(chat: AgentChatViewModel, decision: String) {
        awaitText("Aprobar")
        val currentApproval = runOnUiThread { assertNotNull(chat.uiState.pendingApproval).id }
        onNodeWithText(decision).performClick()
        waitUntil(timeoutMillis = 5_000) {
            runOnUiThread { chat.uiState.pendingApproval?.id?.let { it != currentApproval } == true }
        }
    }

    private fun ComposeUiTest.sendChat(text: String) {
        onNodeWithContentDescription("Mensaje").performTextInput(text)
        onNodeWithText("Enviar").performClick()
    }

    @Test
    fun `navega entre Notas y Acerca de y conserva sus flujos`() = runComposeUiTest {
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
    fun `Notas se actualiza si el reinicio termina después de volver`() = runComposeUiTest {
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
    fun `el menú lateral restaura la subpágina de cada sección`() = runComposeUiTest {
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
    fun `el detalle devuelve un resultado a Acerca de`() = runComposeUiTest {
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

    /** Comprueba la forma de cada inputSchema contra su definición en el esquema del Kore spec. */
    private fun validateInputSchema(definition: JsonObject, value: JsonObject) {
        val properties = definition.getValue("properties").jsonObject
        definition.getValue("required").jsonArray.forEach { assertTrue(it.jsonPrimitive.content in value) }
        assertEquals(emptySet(), value.keys - properties.keys)
        value.forEach { (name, item) ->
            val rule = properties.getValue(name).jsonObject
            rule["const"]?.let { assertEquals(it, item, name) }
            when (val type = rule["type"]?.jsonPrimitive?.content) {
                null -> Unit
                "object" -> assertIs<JsonObject>(item, name)
                "string" -> assertTrue(item is JsonPrimitive && item.isString, name)
                "array" -> {
                    assertEquals(JsonPrimitive("string"), rule.getValue("items").jsonObject["type"])
                    assertIs<JsonArray>(item, name).forEach { assertTrue(it is JsonPrimitive && it.isString, name) }
                }
                else -> error("Tipo inesperado en el esquema del spec: $type")
            }
        }
    }

    private fun ComposeUiTest.awaitText(text: String) =
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun ComposeUiTest.awaitGone(text: String) =
        waitUntil(timeoutMillis = 5_000) { onAllNodesWithText(text).fetchSemanticsNodes().isEmpty() }
}
