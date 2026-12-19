@file:OptIn(ExperimentalCoroutinesApi::class)

package com.keltam.kore.agent.ui

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.keltam.kore.DispatcherProvider
import com.keltam.kore.KoreDispatchers
import com.keltam.kore.agent.LlmBlock
import com.keltam.kore.agent.LlmClient
import com.keltam.kore.agent.LlmRequest
import com.keltam.kore.agent.LlmResponse
import com.keltam.kore.agent.LlmStopReason
import com.keltam.kore.agent.ui.AgentChatUiIntent.Send
import com.keltam.kore.agent.ui.AgentChatUiIntent.UpdateInput
import com.keltam.kore.driver.KoreDriver
import com.keltam.kore.navigation.KoreNavigation
import com.keltam.kore.speech.SpeechRecognizer
import com.keltam.kore.test.awaitIdle
import com.keltam.kore.test.runKoreTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestResult
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.JsonObject
import org.koin.dsl.koinApplication
import org.koin.dsl.module

internal fun withChat(
    llm: LlmClient,
    config: AgentChatConfig? = null,
    queueActions: Boolean = false,
    driver: KoreDriver = KoreDriver(
        navigation = KoreNavigation(),
        specJson = """{"modules":[]}""",
    ),
    speech: SpeechRecognizer? = null,
    test: suspend AgentChatViewModel.(TestScope) -> Unit,
): TestResult = runKoreTest {
    Dispatchers.setMain(dispatcher = UnconfinedTestDispatcher(scheduler = testScheduler))
    val bindings = module {
        factory { SavedStateHandle() }
        single { driver }
        single<LlmClient> { llm }
        if (config != null) {
            single { config }
        }
        if (speech != null) {
            single<SpeechRecognizer> { speech }
        }
    }
    val app = koinApplication { modules(AgentChatKore().koinModule, bindings) }
    val previous = KoreDispatchers.provider
    if (queueActions) {
        KoreDispatchers.provider = object : DispatcherProvider {
            override val main = StandardTestDispatcher(scheduler = testScheduler)
        }
    }
    val vm = app.koin.get<AgentChatViewModel>()
    try {
        vm.test(this)
    } finally {
        vm.viewModelScope.cancel()
        vm.viewModelScope.coroutineContext[Job]?.join()
        app.close()
        KoreDispatchers.provider = previous
        Dispatchers.resetMain()
    }
}

internal suspend fun AgentChatViewModel.sendText(text: String) {
    execUiIntent(intent = UpdateInput(text = text))
    execUiIntent(intent = Send)
    awaitIdle(owner = this)
}

internal class ScriptedClient(
    vararg replies: LlmResponse,
) : LlmClient {
    private val script = replies.toList()
    val requests = mutableListOf<LlmRequest>()

    override suspend fun complete(request: LlmRequest): LlmResponse {
        requests += request
        return script[requests.lastIndex]
    }
}

internal val emptyArgs = JsonObject(content = emptyMap())

internal fun reply(text: String) = LlmResponse(
    content = listOf(element = LlmBlock.Text(text = text)),
    stopReason = LlmStopReason.EndTurn,
)

internal fun calls(vararg names: String) = LlmResponse(
    content = names.mapIndexed { index, name ->
        LlmBlock.ToolUse(
            id = "call-$index",
            name = name,
            input = emptyArgs,
        )
    },
    stopReason = LlmStopReason.ToolUse,
)
