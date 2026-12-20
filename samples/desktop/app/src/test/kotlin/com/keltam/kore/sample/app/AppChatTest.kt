package com.keltam.kore.sample.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.keltam.kore.agent.ui.AgentChatItem
import com.keltam.kore.agent.ui.AgentChatStrings
import com.keltam.kore.agent.ui.AgentChatViewModel
import com.keltam.kore.agent.ui.agentChatViewModel
import com.keltam.kore.agent.ui.rememberAgentChatOwner
import com.keltam.kore.driver.KoreDriver
import com.keltam.kore.output.getOrNull
import com.keltam.kore.sample.notes.NotesTags
import com.keltam.kore.sample.notes.domain.NotesRepository
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.koin.core.Koin
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

@OptIn(ExperimentalTestApi::class)
class AppChatTest {
    private val strings = AgentChatStrings()
    private lateinit var koin: Koin

    @AfterTest
    fun tearDown() = stopApp()

    @Test
    fun givenStyledChat_whenClickingNoteOutsidePanel_thenOpensNote() = assertNotesClickableWithChat(custom = false)

    @Test
    fun givenCustomChat_whenClickingNoteOutsidePanel_thenOpensNote() = assertNotesClickableWithChat(custom = true)

    private fun assertNotesClickableWithChat(custom: Boolean) = runComposeUiTest {
        koin = startApp()
        setContent {
            Box(
                modifier = Modifier.size(
                    width = 720.dp,
                    height = 640.dp,
                ),
            ) {
                App {
                    if (custom) CustomNotesChat() else StyledNotesChat()
                }
            }
        }
        awaitText(text = "Asistente de Notas")
        awaitText(text = "Comprar pan")

        // Toca el texto dentro de la tarjeta, en la parte que queda a la izquierda del panel.
        onNodeWithTag(
            testTag = NotesTags.title(id = 1),
            useUnmergedTree = true,
        ).performTouchInput {
            click(
                position = Offset(
                    x = 5f,
                    y = center.y,
                ),
            )
        }
        awaitText(text = "Nota 1")
    }

    @Test
    fun givenChatChanges_whenApprovingSome_thenAppliesOnlyApprovedChanges() = runComposeUiTest {
        koin = startApp()
        lateinit var chat: AgentChatViewModel
        setContent {
            App {
                val model = agentChatViewModel(owner = rememberAgentChatOwner())
                SideEffect { chat = model }
                StyledNotesChat(model = model)
            }
        }
        awaitText(text = "Comprar pan")

        sendChat(text = "Consulta las notas.")
        awaitText(text = "3 notas")
        waitUntil(timeoutMillis = 5_000) { runOnUiThread { !chat.uiState.running } }
        sendChat(text = "añade compras")
        awaitText(text = "Añade una nota · text: \"compras\"")
        val draft = koin.get<KoreDriver>().dispatch(
            type = "update-draft",
            json = """{"text":"Otro borrador"}""",
        )
        assertNull(actual = draft.error)
        onNodeWithText(text = strings.approve).performClick()
        awaitText(text = "Nota añadida: compras")
        val stored = assertNotNull(actual = koin.get<NotesRepository>().notes().getOrNull())
        assertTrue(actual = stored.any { it.text == "compras" })
        assertTrue(actual = stored.none { it.text == "Otro borrador" })
        assertTrue(
            actual = notesResource().getValue(key = "data").jsonArray.any {
                it.jsonObject["text"] == JsonPrimitive(value = "compras")
            },
        )

        waitUntil(timeoutMillis = 5_000) { runOnUiThread { !chat.uiState.running } }
        sendChat(text = "Añade: Rechazada")
        awaitText(text = strings.approve)
        onNodeWithText(text = strings.reject).performClick()
        awaitText(text = "Una operación quedó sin completar.")
        assertTrue(
            actual = notesResource().getValue(key = "data").jsonArray.none {
                it.jsonObject["text"] == JsonPrimitive(value = "Rechazada")
            },
        )
    }

    @Test
    fun givenChatDeletions_whenDeciding_thenReportsAppliedAndRejectedChanges() = runComposeUiTest {
        koin = startApp()
        lateinit var chat: AgentChatViewModel
        setContent {
            App {
                val model = agentChatViewModel(owner = rememberAgentChatOwner())
                SideEffect { chat = model }
                StyledNotesChat(model = model)
            }
        }
        awaitText(text = "Comprar pan")

        sendChat(text = "Limpia las notas")
        for (text in listOf("Comprar pan", "Llamar a Ana", "Pagar la luz")) {
            awaitText(text = strings.approve)
            val approval = runOnUiThread { assertNotNull(actual = chat.uiState.pendingApproval) }
            val note = approval.call.input
                .getValue(key = "json")
                .jsonObject
                .getValue(key = "note")
                .jsonObject
            assertEquals(
                expected = JsonPrimitive(value = text),
                actual = note["text"],
            )
            assertEquals(
                expected = "Borra la nota confirmada · note: $note",
                actual = approval.description,
            )
            awaitText(text = approval.description)
            val reject = approval.description.contains(other = "Llamar a Ana")
            val decision = if (reject) strings.reject else strings.approve
            if (text == "Pagar la luz") {
                onNodeWithText(text = decision).performClick()
            } else {
                decideAndAwaitNextApproval(
                    chat = chat,
                    decision = decision,
                )
            }
        }
        awaitText(text = "Borrada: Pagar la luz")

        val reply = runOnUiThread {
            chat.uiState.items
                .filterIsInstance<AgentChatItem.Assistant>()
                .last()
                .text
        }
        assertEquals(
            expected = listOf("Borrada: Comprar pan", "Borrado rechazado: Llamar a Ana", "Borrada: Pagar la luz"),
            actual = reply.split("\n\n"),
        )
        assertEquals(
            expected = listOf(element = "Llamar a Ana"),
            actual = notesResource().getValue(key = "data").jsonArray.map {
                it.jsonObject
                    .getValue(key = "text")
                    .jsonPrimitive.content
            },
        )
    }

    @Test
    fun givenMultilineNote_whenSavingAndReloadingThroughChat_thenPreservesText() = runComposeUiTest {
        koin = startApp()
        setContent { App { StyledNotesChat() } }
        awaitText(text = "Comprar pan")

        val text = "Primera línea | detalle\nSegunda línea"
        sendChat(text = "Añade: $text")
        awaitText(text = strings.approve)
        onNodeWithText(text = strings.approve).performClick()
        // La respuesta pasa por Markdown y reparte las líneas en nodos distintos: el contenido exacto lo comprueba el repositorio.
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithText(
                text = "Nota añadida: Primera línea",
                substring = true,
            ).fetchSemanticsNodes().isNotEmpty()
        }

        val stored = assertNotNull(actual = koin.get<NotesRepository>().notes().getOrNull())
        assertEquals(
            expected = 4,
            actual = stored.size,
        )
        assertEquals(
            expected = text,
            actual = stored.single { it.id == 4 }.text,
        )
    }

    @Test
    fun givenNotesLoadFailure_whenQueryingScreenAndChat_thenShowsErrorWithoutException() = runComposeUiTest {
        koin = startApp(
            server = FakeServer(
                latency = Duration.ZERO,
                failNotesLoad = true,
            ),
        )
        setContent { App { StyledNotesChat() } }
        awaitText(text = "Reintentar")
        val notes = notesResource()
        assertEquals(
            expected = JsonPrimitive(value = "error"),
            actual = notes["variant"],
        )
        assertEquals(
            expected = JsonPrimitive(value = "No se pudieron cargar las notas"),
            actual = notes["message"],
        )
        assertEquals(
            expected = JsonNull,
            actual = notes["data"],
        )
        assertEquals(
            expected = setOf("variant", "data", "message"),
            actual = notes.keys,
        )

        sendChat(text = "Consulta las notas")
        awaitText(text = "Error de carga: No se pudieron cargar las notas")
    }

    private suspend fun notesResource(): JsonObject {
        val screen = koin
            .get<KoreDriver>()
            .call(
                name = "kore_screen",
                argumentsJson = "{}",
            ).jsonObject
            .getValue(key = "screens")
            .jsonArray
            .singleOrNull()
            ?.jsonObject
        val state = screen?.get(key = "state") as? JsonObject
        return state?.get(key = "notes") as? JsonObject ?: JsonObject(content = emptyMap())
    }

    private fun ComposeUiTest.decideAndAwaitNextApproval(
        chat: AgentChatViewModel,
        decision: String,
    ) {
        awaitText(text = strings.approve)
        val currentApproval = runOnUiThread { assertNotNull(actual = chat.uiState.pendingApproval).id }
        onNodeWithText(text = decision).performClick()
        waitUntil(timeoutMillis = 5_000) {
            runOnUiThread {
                chat.uiState.pendingApproval
                    ?.id
                    ?.let { it != currentApproval } == true
            }
        }
    }

    private fun ComposeUiTest.sendChat(text: String) {
        onNodeWithContentDescription(label = strings.input).performTextInput(text = text)
        onNodeWithText(text = strings.send).performClick()
    }
}
