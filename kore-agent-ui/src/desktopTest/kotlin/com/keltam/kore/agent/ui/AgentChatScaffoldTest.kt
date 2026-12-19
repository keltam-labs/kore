package com.keltam.kore.agent.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.hasImeAction
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.keltam.kore.agent.KoreAgentToolCall
import com.keltam.kore.agent.KoreAgentToolStatus
import com.keltam.kore.speech.SpeechAvailability
import com.keltam.kore.speech.SpeechError
import com.keltam.kore.speech.SpeechUnavailableReason
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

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
                AgentChatScaffold(
                    state,
                    {},
                    messages = { BasicText("Historial propio") },
                )
            } else {
                AgentChatScaffold(
                    state,
                    {},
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
            "Encabezado propio",
            "Usuario: Hola",
            "Agente: Listo",
            "Paso: Guardar",
            "Confirmación: Guardar nota",
            "Entrada propia",
        ).forEach { onNodeWithText(it).assertIsDisplayed() }
        runOnIdle { replaceMessages = true }
        onNodeWithText("Historial propio").assertIsDisplayed()
        onNodeWithText("Usuario: Hola").assertDoesNotExist()
    }

    @Test
    fun muestraEsperaMarkdownPasosConfirmacionYError() = runComposeUiTest {
        var state by mutableStateOf(
            AgentChatUiState(
                running = true,
                thinking = true,
            ),
        )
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
                listOf(
                    AgentChatUiIntent.Cancel,
                    AgentChatUiIntent.Approve(approval.id),
                    AgentChatUiIntent.Reject(approval.id),
                ),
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
        onNodeWithText(
            "Sin conexión",
            substring = true,
        ).assertIsDisplayed()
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
                    listOf(
                        AgentChatUiIntent.Cancel,
                        AgentChatUiIntent.Approve(approval.id),
                        AgentChatUiIntent.Reject(approval.id),
                    )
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
                    if (intent is AgentChatUiIntent.UpdateInput) {
                        state = state.copy(input = intent.text)
                    }
                    intents += intent
                })
            }
        }
        val editor = onNodeWithContentDescription(strings.input)
        editor.assertIsDisplayed().assertWidthIsAtLeast(60.dp).performTextInput("Hola")
        onNodeWithContentDescription(strings.send).assertIsDisplayed().performClick()
        runOnIdle {
            state = state.copy(
                running = true,
                pendingApproval = approval,
            )
        }
        editor.assertWidthIsAtLeast(60.dp)
        onNodeWithContentDescription(strings.approve).assertIsDisplayed().performClick()
        onNodeWithContentDescription(strings.reject).assertIsDisplayed().performClick()
        onNodeWithContentDescription(strings.cancel).assertIsDisplayed().performClick()
        runOnIdle {
            assertEquals("Hola", state.input)
            assertEquals(
                listOf(
                    AgentChatUiIntent.Send,
                    AgentChatUiIntent.Approve(approval.id),
                    AgentChatUiIntent.Reject(approval.id),
                    AgentChatUiIntent.Cancel,
                ),
                intents.filterNot { it is AgentChatUiIntent.UpdateInput },
            )
        }
    }

    @Test
    fun apilaLaDescripcionYLasAccionesDe72A120DpDeAncho() = runComposeUiTest {
        var width by mutableStateOf(120.dp)
        var height by mutableStateOf(140.dp)
        val intents = mutableListOf<AgentChatUiIntent>()
        setContent {
            Box(Modifier.size(width, height)) {
                AgentChatDefaults.Approval(
                    approval,
                    { intents.add(it) },
                    strings = strings,
                )
            }
        }

        val description = onNodeWithText(approval.description)
        val approve = onNodeWithContentDescription(strings.approve)
        val reject = onNodeWithContentDescription(strings.reject)
        for (size in listOf(72.dp, 96.dp, 120.dp)) {
            runOnIdle { width = size }
            description.assertIsDisplayed().assertWidthIsAtLeast(size)
            approve.assertIsDisplayed().assertIsEnabled()
            reject.assertIsDisplayed().assertIsEnabled()
            val descriptionBounds = description.fetchSemanticsNode().boundsInRoot
            val approveBounds = approve.fetchSemanticsNode().boundsInRoot
            assertTrue(descriptionBounds.bottom <= approveBounds.top)
            approve.performClick()
            reject.performClick()
        }

        runOnIdle { height = 20.dp }
        approve.assertIsNotEnabled()
        reject.assertIsDisplayed().assertIsEnabled().performClick()
        runOnIdle {
            val decisions = listOf(AgentChatUiIntent.Approve(approval.id), AgentChatUiIntent.Reject(approval.id))
            assertEquals(List(3) { decisions }.flatten() + AgentChatUiIntent.Reject(approval.id), intents)
        }
    }

    @Test
    fun conservaElMinimoDeEntradaConDescripcionLargaDe160A300Dp() = runComposeUiTest {
        var height by mutableStateOf(160.dp)
        val style = AgentChatStyle()
        val longApproval = approval.copy(description = "Guardar la nota y todos sus cambios. ".repeat(40))
        setContent {
            Box(Modifier.size(300.dp, height)) {
                AgentChatScaffold(
                    AgentChatUiState(pendingApproval = longApproval),
                    {},
                    style = style,
                )
            }
        }
        for (size in listOf(160.dp, 180.dp, 220.dp, 260.dp, 300.dp)) {
            runOnIdle { height = size }
            onNodeWithText(strings.title).assertIsDisplayed()
            onNodeWithText(longApproval.description).assertIsDisplayed()
            onNodeWithText(strings.approve).assertIsDisplayed().assertIsEnabled()
            onNodeWithText(strings.reject).assertIsDisplayed()
            onNodeWithContentDescription(strings.input).assertIsDisplayed().assertHeightIsAtLeast(style.controlSize)
        }
    }

    @Test
    fun conservaLaFilaDeEntradaAAmbosLadosDe56DpConAvisoDeVoz() = runComposeUiTest {
        var height by mutableStateOf(55.dp)
        val style = AgentChatStyle()
        val state = AgentChatUiState(
            voice = AgentChatVoiceState(
                availability = SpeechAvailability.Available,
                listening = true,
            ),
        )
        setContent {
            Box(Modifier.size(300.dp, height)) {
                AgentChatDefaults.Input(state, {}, style)
            }
        }

        for (size in listOf(55.dp, 57.dp)) {
            runOnIdle { height = size }
            onNodeWithContentDescription(strings.input).assertIsDisplayed().assertHeightIsAtLeast(style.controlSize)
            onNodeWithContentDescription(
                strings.startDictation,
            ).assertIsDisplayed().assertHeightIsAtLeast(style.controlSize)
            onNodeWithText(strings.send).assertIsDisplayed().assertHeightIsAtLeast(style.controlSize)
            val notice = onNodeWithText(strings.voiceListening)
            if (size < 56.dp) {
                notice.assertDoesNotExist()
            } else {
                notice.assertExists()
            }
        }
    }

    @Test
    fun vozNoDisponibleOcultaLosControlesYSoloAnunciaUnIntentoFallido() = runComposeUiTest {
        val reason = SpeechUnavailableReason.NoMicrophone
        var state by mutableStateOf(
            AgentChatUiState(
                voice = AgentChatVoiceState(availability = SpeechAvailability.Unavailable(reason)),
            ),
        )
        setContent {
            Box(Modifier.size(300.dp, 120.dp)) {
                AgentChatDefaults.Input(state, {}, AgentChatStyle())
            }
        }

        onNodeWithContentDescription(strings.startDictation).assertDoesNotExist()
        onNodeWithContentDescription(strings.enableVoiceMode).assertDoesNotExist()
        onNodeWithText(strings.voiceNoMicrophone).assertDoesNotExist()

        runOnIdle { state = state.copy(voice = state.voice.copy(error = SpeechError.Unavailable(reason))) }
        onNodeWithText(strings.voiceNoMicrophone).assertIsDisplayed()
        onNodeWithContentDescription(strings.enableVoiceMode).assertDoesNotExist()
    }

    @Test
    fun sigueElFinalSoloCuandoYaEstaCerca() = runComposeUiTest {
        var state by mutableStateOf(AgentChatUiState(items = List(30) { AgentChatItem.User("Mensaje $it") }))
        setContent {
            Box(Modifier.size(300.dp, 260.dp)) { AgentChatScaffold(state, {}) }
        }

        onNodeWithText("Mensaje 29").assertIsDisplayed()
        onNode(hasScrollToIndexAction()).performScrollToIndex(0)
        runOnIdle { state = state.copy(items = state.items + AgentChatItem.User("Mensaje nuevo")) }
        onNodeWithText("Mensaje 0").assertIsDisplayed()
        onNodeWithText("Mensaje nuevo").assertDoesNotExist()

        onNode(hasScrollToIndexAction()).performScrollToIndex(30)
        runOnIdle {
            state = state.copy(
                running = true,
                thinking = true,
            )
        }
        onNodeWithText(strings.waiting).assertIsDisplayed()
        runOnIdle {
            state = state.copy(
                running = false,
                thinking = false,
                error = "Sin conexión",
            )
        }
        onNodeWithText(
            "Sin conexión",
            substring = true,
        ).assertIsDisplayed()
    }

    @Test
    fun ofreceEnviarEnElImeYConservaLaSemanticaEditable() = runComposeUiTest {
        var state by mutableStateOf(AgentChatUiState())
        var sent = 0
        setContent {
            Box(Modifier.size(140.dp, 240.dp)) {
                AgentChatScaffold(state, { intent ->
                    when (intent) {
                        is AgentChatUiIntent.UpdateInput -> state = state.copy(input = intent.text)
                        AgentChatUiIntent.Send -> sent++
                        else -> Unit
                    }
                })
            }
        }
        val editor = onNode(hasSetTextAction() and hasImeAction(ImeAction.Send))
        onNodeWithContentDescription(strings.input).assertExists()
        onNodeWithText(strings.input).assertDoesNotExist()
        editor.performClick().performImeAction()
        runOnIdle { assertEquals(0, sent) }
        editor.performTextInput("Hola")
        val send = onNodeWithContentDescription(strings.send)
        send.assertIsEnabled()
        onNodeWithText("↑").assertDoesNotExist()
        editor.performImeAction()
        runOnIdle { assertEquals(1, sent) }
    }

    @Test
    fun permiteEmbeberElHistorialDentroDeUnPadreDesplazableConAltoAcotado() = runComposeUiTest {
        setContent {
            Column(
                Modifier
                    .size(300.dp, 240.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                AgentChatScaffold(
                    AgentChatUiState(items = List(20) { AgentChatItem.User("Mensaje $it") }),
                    {},
                    Modifier.heightIn(max = 240.dp),
                )
            }
        }
        onNodeWithText("Mensaje 19").assertIsDisplayed()
        onNodeWithContentDescription(strings.input).assertIsDisplayed()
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
