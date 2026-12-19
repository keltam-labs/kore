package com.ejemplo.chat

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.runComposeUiTest
import com.keltam.kore.agent.KoreAgentToolStatus
import com.keltam.kore.agent.LlmBlock
import com.keltam.kore.agent.LlmClient
import com.keltam.kore.agent.LlmRequest
import com.keltam.kore.agent.LlmResponse
import com.keltam.kore.agent.LlmStopReason
import com.keltam.kore.agent.ui.AgentChatConfig
import com.keltam.kore.agent.ui.AgentChatItem
import com.keltam.kore.agent.ui.AgentChatOwner
import com.keltam.kore.agent.ui.AgentChatUiIntent
import com.keltam.kore.agent.ui.AgentChatUiState
import com.keltam.kore.agent.ui.AgentChatViewModel
import com.keltam.kore.agent.ui.AgentChatVoiceState
import com.keltam.kore.agent.ui.agentChatViewModel
import com.keltam.kore.agent.ui.rememberAgentChatOwner
import com.keltam.kore.driver.KoreDriver
import com.keltam.kore.navigation.KoreNavHost
import com.keltam.kore.navigation.KoreNavigationResult
import com.keltam.kore.speech.FakeSpeechRecognizer
import com.keltam.kore.speech.SpeechEvent
import com.keltam.kore.speech.SpeechRecognizer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.koin.core.context.stopKoin
import org.koin.dsl.module
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class PublishedChatTest {
    @Test
    fun givenPublishedChatBesideNotes_whenApprovingDispatch_thenOnlyNotesAreOperable() =
        checkPublishedDispatch(replaceScreen = false)

    @Test
    fun givenVisibleApproval_whenScreenChangesBeforeApproving_thenTheStepFailsAndTheTurnContinues() =
        checkPublishedDispatch(replaceScreen = true)

    @Test
    fun givenPublishedChatWithRecognizer_whenDictating_thenUsesTheKoinBinding() = runComposeUiTest {
        val speech = FakeSpeechRecognizer()
        val app = startChatConsumer(
            module {
                single<SpeechRecognizer> { speech }
                single<LlmClient> { LlmClient { error("El dictado solo edita el borrador") } }
            },
        )
        var chatOwner: AgentChatOwner? = null
        lateinit var chat: AgentChatViewModel
        try {
            app.koin.get<KoreDriver>()
            setContent {
                val owner = rememberAgentChatOwner()
                chatOwner = owner
                chat = agentChatViewModel(owner)
            }
            runOnIdle { chat.execUiIntent(AgentChatUiIntent.StartDictation) }
            waitUntil(timeoutMillis = 5_000) { speech.listenCount == 1 }
            runOnIdle { speech.emit(SpeechEvent.Final("Nota dictada")) }
            waitUntil(timeoutMillis = 5_000) { chat.uiState.input == "Nota dictada" }
        } finally {
            chatOwner?.let { owner -> runOnUiThread { owner.viewModelStore.clear() } }
            stopKoin()
        }
    }

    private fun checkPublishedDispatch(replaceScreen: Boolean) = runComposeUiTest {
        var chatOwner: AgentChatOwner? = null
        val args = mutableMapOf<String, JsonElement>()
        val config = AgentChatConfig(systemPrompt = "Instrucciones de Notas")
        val requests = mutableListOf<LlmRequest>()
        val response = if (replaceScreen) "La pantalla cambió" else "Nota añadida"
        val client = LlmClient { request ->
            requests += request
            if (requests.size == 1) {
                val call = LlmBlock.ToolUse("add", "kore_dispatch", JsonObject(args.toMap()))
                LlmResponse(listOf(call), LlmStopReason.ToolUse)
            } else {
                LlmResponse(listOf(LlmBlock.Text(response)), LlmStopReason.EndTurn)
            }
        }
        val app = startChatConsumer(
            module {
                single<LlmClient> { client }
                single { config }
            },
        )
        try {
            val driver = app.koin.get<KoreDriver>()
            lateinit var chat: AgentChatViewModel
            setContent {
                val owner = rememberAgentChatOwner()
                chatOwner = owner
                chat = agentChatViewModel(owner)
                KoreNavHost(NotesRoute)
            }
            onNodeWithText("Notas: 0").assertIsDisplayed()
            val screen = driver
                .screens()
                .getValue("screens")
                .jsonArray
                .single()
                .jsonObject
            val screenId = screen.getValue("screen")
            assertEquals(JsonPrimitive("notas"), screen.getValue("route").jsonObject["type"])
            val intents = screen.getValue("intents").jsonArray.associate {
                it.jsonObject
                    .getValue("type")
                    .jsonPrimitive.content to it.jsonObject.getValue("description")
            }
            assertEquals(
                mapOf(
                    "add-note" to JsonPrimitive("Añade una nota"),
                    "clear-notes" to JsonPrimitive("Limpia las notas"),
                ),
                intents,
            )
            val navigate = driver.call(
                "kore_navigate",
                """{"type":"com.keltam.kore.agent.ui.AgentChatViewModel","json":{}}""",
            )
            assertEquals("unknown_route", errorCode(navigate.jsonObject))
            val dispatch = driver.call(
                "kore_dispatch",
                buildJsonObject {
                    put("screen", screenId)
                    put("type", "com.keltam.kore.agent.ui.AgentChatUiIntent.Send")
                    put("json", JsonObject(emptyMap()))
                },
            )
            assertEquals("unknown_intent", errorCode(dispatch.jsonObject))

            args["host"] = screen.getValue("host")
            args["screen"] = screenId
            args["type"] = JsonPrimitive("add-note")
            args["json"] = JsonObject(emptyMap())
            val fallback = driver.tools().single { it.name == "kore_dispatch" }.description
            assertEquals(
                fallback,
                driver.toolDescription("kore_dispatch", JsonObject(args + ("screen" to JsonPrimitive("anterior")))),
            )
            assertEquals(
                "Limpia las notas",
                driver.toolDescription("kore_dispatch", JsonObject(args + ("type" to JsonPrimitive("clear-notes")))),
            )
            runOnIdle {
                chat.execUiIntent(AgentChatUiIntent.UpdateInput("Añade una nota"))
                chat.execUiIntent(AgentChatUiIntent.Send)
            }
            waitUntil(timeoutMillis = 5_000) { chat.uiState.pendingApproval != null }
            val pending = assertNotNull(chat.uiState.pendingApproval)
            assertEquals("Añade una nota", pending.description)
            onNodeWithText("Notas: 0").assertIsDisplayed()
            if (replaceScreen) {
                assertIs<KoreNavigationResult.Navigated>(driver.navigate("notas", "{}").outcome)
                onNodeWithText("Notas: 0").assertIsDisplayed()
                val current = driver
                    .screens()
                    .getValue("screens")
                    .jsonArray
                    .single()
                    .jsonObject
                assertNotEquals(screenId, current.getValue("screen"))
                assertEquals(pending, chat.uiState.pendingApproval)
            }
            runOnIdle { chat.execUiIntent(AgentChatUiIntent.Approve(pending.id)) }
            waitUntil(timeoutMillis = 5_000) { !chat.uiState.running }
            assertEquals(2, requests.size)
            assertEquals(config.systemPrompt, requests.first().system)
            val toolNames = requests.first().tools.map { it.name }
            assertTrue(toolNames.isNotEmpty())
            assertEquals(driver.tools().map { it.name }, toolNames)
            val result = requests
                .last()
                .messages
                .last()
                .content
                .filterIsInstance<LlmBlock.ToolResult>()
                .single()
            assertEquals(replaceScreen, result.isError)
            if (replaceScreen) {
                assertEquals("stale", errorCode(Json.parseToJsonElement(result.content).jsonObject))
            }
            val step = chat.uiState.items
                .filterIsInstance<AgentChatItem.Step>()
                .single()
            assertEquals(if (replaceScreen) KoreAgentToolStatus.Failed else KoreAgentToolStatus.Succeeded, step.status)
            assertNull(chat.uiState.pendingApproval)
            assertNull(chat.uiState.error)
            assertEquals(AgentChatItem.Assistant(response), chat.uiState.items.last())
            onNodeWithText(if (replaceScreen) "Notas: 0" else "Notas: 1").assertIsDisplayed()
        } finally {
            // Sin esperar a la inactividad: si el cuerpo falló a mitad de turno, la limpieza no debe colgarse.
            chatOwner?.let { owner ->
                runOnUiThread { owner.viewModelStore.clear() }
            }
            stopKoin()
        }
    }

    @Test
    fun givenSuspendedMutation_whenCancelling_thenPublishesItsResultAndStopsTheTurn() =
        checkStoppingDispatch(AgentChatUiIntent.Cancel)

    @Test
    fun givenSuspendedMutation_whenClearing_thenPublishesItsResultBeforeResetting() =
        checkStoppingDispatch(AgentChatUiIntent.Clear)

    private fun checkStoppingDispatch(stop: AgentChatUiIntent) = runComposeUiTest {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val requests = mutableListOf<LlmRequest>()
        val observedStatuses = mutableListOf<KoreAgentToolStatus>()
        lateinit var arguments: JsonObject
        var chatOwner: AgentChatOwner? = null
        var observer: Job? = null
        val app = startChatConsumer(
            module {
                single<BeforeAddingNote> {
                    BeforeAddingNote {
                        entered.complete(Unit)
                        release.await()
                    }
                }
                single<LlmClient> {
                    LlmClient { request ->
                        requests += request
                        if (requests.size == 1) {
                            LlmResponse(
                                listOf(LlmBlock.ToolUse("add", "kore_dispatch", arguments)),
                                LlmStopReason.ToolUse,
                            )
                        } else {
                            LlmResponse(listOf(LlmBlock.Text("Respuesta inesperada")), LlmStopReason.EndTurn)
                        }
                    }
                }
            },
        )
        try {
            val driver = app.koin.get<KoreDriver>()
            lateinit var chat: AgentChatViewModel
            setContent {
                val owner = rememberAgentChatOwner()
                chatOwner = owner
                chat = agentChatViewModel(owner)
                KoreNavHost(NotesRoute)
            }
            onNodeWithText("Notas: 0").assertIsDisplayed()
            val screen = driver
                .screens()
                .getValue("screens")
                .jsonArray
                .single()
                .jsonObject
            arguments = buildJsonObject {
                put("screen", screen.getValue("screen"))
                put("type", "add-note")
                put("json", JsonObject(emptyMap()))
            }
            runOnIdle {
                // Clear borra el paso inmediatamente después de publicar su resultado.
                observer = CoroutineScope(Dispatchers.Unconfined).launch {
                    chat.uiStateFlow.collect { state ->
                        state.items.filterIsInstance<AgentChatItem.Step>().singleOrNull()?.let {
                            observedStatuses += it.status
                        }
                    }
                }
                chat.execUiIntent(AgentChatUiIntent.UpdateInput("Añade una nota"))
                chat.execUiIntent(AgentChatUiIntent.Send)
            }
            waitUntil(timeoutMillis = 5_000) { chat.uiState.pendingApproval != null }
            runOnIdle {
                chat.execUiIntent(AgentChatUiIntent.Approve(assertNotNull(chat.uiState.pendingApproval).id))
            }
            waitUntil(timeoutMillis = 5_000) { entered.isCompleted }
            runOnIdle {
                chat.execUiIntent(stop)
                chat.execUiIntent(AgentChatUiIntent.UpdateInput("Repite"))
                chat.execUiIntent(AgentChatUiIntent.Send)
            }
            waitUntil(timeoutMillis = 5_000) { chat.uiState.input == "Repite" }
            runOnIdle {
                assertTrue(chat.uiState.running)
                assertEquals(1, requests.size)
                assertEquals(
                    KoreAgentToolStatus.Running,
                    chat.uiState.items
                        .filterIsInstance<AgentChatItem.Step>()
                        .single()
                        .status,
                )
                release.complete(Unit)
            }

            waitUntil(timeoutMillis = 5_000) { !chat.uiState.running }
            onNodeWithText("Notas: 1").assertIsDisplayed()
            runOnIdle {
                assertEquals(1, requests.size)
                assertEquals(KoreAgentToolStatus.Succeeded, observedStatuses.last())
                assertFalse(KoreAgentToolStatus.Cancelled in observedStatuses)
                if (stop == AgentChatUiIntent.Clear) {
                    assertEquals(AgentChatUiState(), chat.uiState.copy(voice = AgentChatVoiceState()))
                } else {
                    assertEquals(
                        KoreAgentToolStatus.Succeeded,
                        chat.uiState.items
                            .filterIsInstance<AgentChatItem.Step>()
                            .single()
                            .status,
                    )
                    assertEquals("Repite", chat.uiState.input)
                }
            }
        } finally {
            observer?.cancel()
            release.complete(Unit)
            chatOwner?.let { owner -> runOnUiThread { owner.viewModelStore.clear() } }
            stopKoin()
        }
    }

    private fun errorCode(result: JsonObject): String = result
        .getValue("error")
        .jsonObject
        .getValue("code")
        .jsonPrimitive.content
}
