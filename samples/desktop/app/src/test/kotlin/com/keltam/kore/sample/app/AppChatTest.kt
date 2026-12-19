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
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.unit.dp
import com.keltam.kore.agent.ui.AgentChatItem
import com.keltam.kore.agent.ui.AgentChatViewModel
import com.keltam.kore.agent.ui.agentChatViewModel
import com.keltam.kore.agent.ui.rememberAgentChatOwner
import com.keltam.kore.driver.KoreDriver
import com.keltam.kore.output.getOrNull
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
            Box(Modifier.size(720.dp, 640.dp)) {
                App {
                    if (custom) CustomNotesChat() else StyledNotesChat()
                }
            }
        }
        awaitText("Asistente de Notas")
        awaitText("Comprar pan")

        // Toca el texto dentro de la tarjeta, en la parte que queda a la izquierda del panel.
        onNodeWithText(
            "Comprar pan",
            useUnmergedTree = true,
        ).performTouchInput {
            click(Offset(5f, center.y))
        }
        awaitText("Nota 1")
    }

    @Test
    fun givenChatChanges_whenApprovingSome_thenAppliesOnlyApprovedChanges() = runComposeUiTest {
        koin = startApp()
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
        assertTrue(
            notesResource().getValue("data").jsonArray.any {
                it.jsonObject["text"] == JsonPrimitive("compras")
            },
        )

        waitUntil(timeoutMillis = 5_000) { runOnUiThread { !chat.uiState.running } }
        sendChat("Añade: Rechazada")
        awaitText("Aprobar")
        onNodeWithText("Rechazar").performClick()
        awaitText("Una operación quedó sin completar.")
        assertTrue(
            notesResource().getValue("data").jsonArray.none {
                it.jsonObject["text"] == JsonPrimitive("Rechazada")
            },
        )
    }

    @Test
    fun givenChatDeletions_whenDeciding_thenReportsAppliedAndRejectedChanges() = runComposeUiTest {
        koin = startApp()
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
            val note = approval.call.input
                .getValue("json")
                .jsonObject
                .getValue("note")
                .jsonObject
            assertEquals(JsonPrimitive(text), note["text"])
            assertEquals("Borra la nota confirmada · note: $note", approval.description)
            awaitText(approval.description)
            val decision = if (approval.description.contains("Llamar a Ana")) "Rechazar" else "Aprobar"
            if (text == "Pagar la luz") {
                onNodeWithText(decision).performClick()
            } else {
                decideAndAwaitNextApproval(chat, decision)
            }
        }
        awaitText("Borrada: Pagar la luz")

        val reply = runOnUiThread {
            chat.uiState.items
                .filterIsInstance<AgentChatItem.Assistant>()
                .last()
                .text
        }
        assertEquals(
            listOf("Borrada: Comprar pan", "Borrado rechazado: Llamar a Ana", "Borrada: Pagar la luz"),
            reply.split("\n\n"),
        )
        assertEquals(
            listOf("Llamar a Ana"),
            notesResource().getValue("data").jsonArray.map {
                it.jsonObject
                    .getValue("text")
                    .jsonPrimitive.content
            },
        )
    }

    @Test
    fun givenMultilineNote_whenSavingAndReloadingThroughChat_thenPreservesText() = runComposeUiTest {
        koin = startApp()
        setContent { App { StyledNotesChat() } }
        awaitText("Comprar pan")

        val text = "Primera línea | detalle\nSegunda línea"
        sendChat("Añade: $text")
        awaitText("Aprobar")
        onNodeWithText("Aprobar").performClick()
        // La respuesta pasa por Markdown y reparte las líneas en nodos distintos: el contenido exacto lo comprueba el repositorio.
        waitUntil(timeoutMillis = 5_000) {
            onAllNodesWithText(
                "Nota añadida: Primera línea",
                substring = true,
            ).fetchSemanticsNodes().isNotEmpty()
        }

        val stored = assertNotNull(koin.get<NotesRepository>().notes().getOrNull())
        assertEquals(4, stored.size)
        assertEquals(text, stored.single { it.id == 4 }.text)
    }

    @Test
    fun givenNotesLoadFailure_whenQueryingScreenAndChat_thenShowsErrorWithoutException() = runComposeUiTest {
        koin = startApp(
            FakeServer(
                latency = Duration.ZERO,
                failNotesLoad = true,
            ),
        )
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
        val screen = koin
            .get<KoreDriver>()
            .call("kore_screen", "{}")
            .jsonObject
            .getValue("screens")
            .jsonArray
            .singleOrNull()
            ?.jsonObject
        val state = screen?.get("state") as? JsonObject
        return state?.get("notes") as? JsonObject ?: JsonObject(emptyMap())
    }

    private fun ComposeUiTest.decideAndAwaitNextApproval(
        chat: AgentChatViewModel,
        decision: String,
    ) {
        awaitText("Aprobar")
        val currentApproval = runOnUiThread { assertNotNull(chat.uiState.pendingApproval).id }
        onNodeWithText(decision).performClick()
        waitUntil(timeoutMillis = 5_000) {
            runOnUiThread {
                chat.uiState.pendingApproval
                    ?.id
                    ?.let { it != currentApproval } == true
            }
        }
    }

    private fun ComposeUiTest.sendChat(text: String) {
        onNodeWithContentDescription("Mensaje").performTextInput(text)
        onNodeWithText("Enviar").performClick()
    }
}
