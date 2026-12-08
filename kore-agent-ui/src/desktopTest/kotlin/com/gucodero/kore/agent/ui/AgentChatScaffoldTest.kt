package com.gucodero.kore.agent.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.dp
import com.gucodero.kore.agent.KoreAgentToolCall
import com.gucodero.kore.agent.KoreAgentToolStatus
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class AgentChatScaffoldTest {
    private val call = KoreAgentToolCall("1", "kore_dispatch", JsonObject(emptyMap()))
    private val approval = AgentChatApproval(AgentChatApprovalId(1, 0), call, "Guardar nota")
    private val strings = AgentChatStrings()

    @Test
    fun reemplazaTodosLosSlots() = runComposeUiTest {
        var state by mutableStateOf(AgentChatUiState())
        var replaceMessages by mutableStateOf(false)
        setContent {
            if (replaceMessages) {
                AgentChatScaffold(state, {}, messages = { BasicText("Historial propio") })
            } else {
                AgentChatScaffold(
                    state, {},
                    header = { BasicText("Encabezado propio") },
                    userMessage = { BasicText("Usuario: ${it.text}") },
                    assistantMessage = { BasicText("Agente: ${it.text}") },
                    toolCall = { BasicText("Paso: ${it.description}") },
                    approval = { BasicText("Confirmación: ${it.description}") },
                    input = { BasicText("Entrada propia") },
                    empty = { BasicText("Vacío propio") },
                )
            }
        }
        onNodeWithText("Vacío propio").assertIsDisplayed()
        runOnIdle {
            state = AgentChatUiState(
                items = listOf(
                    AgentChatItem.User("Hola"),
                    AgentChatItem.Assistant("Listo"),
                    AgentChatItem.Step(call, "Guardar", KoreAgentToolStatus.Running),
                ),
                pendingApproval = approval,
            )
        }
        listOf(
            "Encabezado propio", "Usuario: Hola", "Agente: Listo", "Paso: Guardar",
            "Confirmación: Guardar nota", "Entrada propia",
        ).forEach { onNodeWithText(it).assertIsDisplayed() }
        runOnIdle { replaceMessages = true }
        onNodeWithText("Historial propio").assertIsDisplayed()
        onNodeWithText("Usuario: Hola").assertDoesNotExist()
    }

    @Test
    fun muestraEsperaMarkdownPasosConfirmacionYError() = runComposeUiTest {
        var state by mutableStateOf(AgentChatUiState(running = true, thinking = true))
        val intents = mutableListOf<AgentChatUiIntent>()
        setContent { AgentChatScaffold(state, { intents.add(it) }) }
        onNodeWithText(strings.waiting).assertIsDisplayed()
        onNodeWithContentDescription(strings.input).assertIsNotEnabled()
        onNodeWithText(strings.cancel).performClick()
        runOnIdle {
            state = AgentChatUiState(
                items = listOf(AgentChatItem.User("Hola"), AgentChatItem.Assistant("## **Respuesta**")),
                running = true,
                pendingApproval = approval,
            )
        }
        onNodeWithText("Hola").assertIsDisplayed()
        onNodeWithText("Respuesta").assertIsDisplayed()
        onNodeWithText(approval.description).assertIsDisplayed()
        onNodeWithText(strings.approve).performClick()
        onNodeWithText(strings.reject).performClick()
        runOnIdle {
            assertEquals(
                listOf(AgentChatUiIntent.Cancel, AgentChatUiIntent.Approve(approval.id), AgentChatUiIntent.Reject(approval.id)),
                intents,
            )
        }
        val statuses = listOf(
            KoreAgentToolStatus.Running to strings.running,
            KoreAgentToolStatus.Succeeded to strings.succeeded,
            KoreAgentToolStatus.Failed to strings.failed,
            KoreAgentToolStatus.Cancelled to strings.cancelled,
        )
        for ((status, label) in statuses) {
            runOnIdle { state = AgentChatUiState(items = listOf(AgentChatItem.Step(call, "Guardar", status))) }
            onNodeWithText("Guardar").assertIsDisplayed()
            onNodeWithText(label).assertIsDisplayed()
        }
        runOnIdle { state = AgentChatUiState(error = "Sin conexión") }
        onNodeWithText("Sin conexión", substring = true).assertIsDisplayed()
    }

    @Test
    fun conservaEntradaCancelacionYConfirmacionDe80A120Dp() = runComposeUiTest {
        var height by mutableStateOf(120.dp)
        val intents = mutableListOf<AgentChatUiIntent>()
        setContent {
            Box(Modifier.size(300.dp, height)) {
                AgentChatScaffold(
                    AgentChatUiState(
                        input = "Borrador",
                        running = true,
                        items = List(30) { AgentChatItem.User("Mensaje anterior $it") },
                        pendingApproval = approval,
                    ),
                    { intents.add(it) },
                )
            }
        }
        for (size in listOf(120.dp, 100.dp, 80.dp)) {
            runOnIdle { height = size }
            onNodeWithText(strings.title).assertDoesNotExist()
            onNodeWithContentDescription(strings.input).assertIsDisplayed()
            onNodeWithText(approval.description).assertIsDisplayed()
            onNodeWithText(strings.cancel).assertIsDisplayed().performClick()
            onNodeWithText(strings.approve).assertIsDisplayed().performClick()
            onNodeWithText(strings.reject).assertIsDisplayed().performClick()
        }
        runOnIdle {
            assertEquals(
                List(3) {
                    listOf(AgentChatUiIntent.Cancel, AgentChatUiIntent.Approve(approval.id), AgentChatUiIntent.Reject(approval.id))
                }.flatten(),
                intents,
            )
        }
    }

    @Test
    fun puedeEditarYEnviarCon120DpDeAncho() = runComposeUiTest {
        var state by mutableStateOf(AgentChatUiState())
        val intents = mutableListOf<AgentChatUiIntent>()
        setContent {
            Box(Modifier.size(120.dp, 260.dp)) {
                AgentChatScaffold(state, { intent ->
                    if (intent is AgentChatUiIntent.UpdateInput) state = state.copy(input = intent.text)
                    intents += intent
                })
            }
        }
        val editor = onNodeWithContentDescription(strings.input)
        editor.assertIsDisplayed().assertWidthIsAtLeast(60.dp).performTextInput("Hola")
        onNodeWithContentDescription(strings.send).assertIsDisplayed().performClick()
        runOnIdle { state = state.copy(running = true, pendingApproval = approval) }
        editor.assertWidthIsAtLeast(60.dp)
        onNodeWithContentDescription(strings.approve).assertIsDisplayed().performClick()
        onNodeWithContentDescription(strings.reject).assertIsDisplayed().performClick()
        onNodeWithContentDescription(strings.cancel).assertIsDisplayed().performClick()
        runOnIdle {
            assertEquals("Hola", state.input)
            assertEquals(
                listOf(AgentChatUiIntent.Send, AgentChatUiIntent.Approve(approval.id),
                    AgentChatUiIntent.Reject(approval.id), AgentChatUiIntent.Cancel),
                intents.filterNot { it is AgentChatUiIntent.UpdateInput },
            )
        }
    }

    @Test
    fun enterEnviaYShiftEnterAgregaUnaLinea() = runComposeUiTest {
        var state by mutableStateOf(AgentChatUiState(input = "Hola"))
        var sent = 0
        setContent {
            AgentChatScaffold(state, { intent ->
                when (intent) {
                    is AgentChatUiIntent.UpdateInput -> state = state.copy(input = intent.text)
                    AgentChatUiIntent.Send -> sent++
                    else -> Unit
                }
            })
        }
        val editor = onNodeWithContentDescription(strings.input)
        editor.performClick()
        editor.performKeyInput { withKeyDown(Key.ShiftLeft) { pressKey(Key.Enter) } }
        runOnIdle {
            assertEquals("Hola", state.input.replace("\n", ""))
            assertEquals(5, state.input.length)
            assertEquals(0, sent)
        }
        editor.performKeyInput { pressKey(Key.Enter) }
        runOnIdle { assertEquals(1, sent) }
    }
}
