package com.keltam.kore.agent.ui

import com.keltam.kore.KoreModule
import com.keltam.kore.agent.KoreAgentToolCall
import kotlin.time.Duration

/** Decides which calls must wait for user confirmation before reaching the driver. */
public fun interface AgentChatApprovalPolicy {
    public fun requiresApproval(call: KoreAgentToolCall): Boolean

    public companion object {
        /** Allows driver reads and requests confirmation for all other tools. */
        public val Default: AgentChatApprovalPolicy = AgentChatApprovalPolicy { call ->
            call.name !in setOf("kore_screen", "kore_route", "kore_history", "kore_spec")
        }
    }
}

/**
 * Optional configuration the app can register in Koin alongside its model client.
 *
 * @property voiceFinalTimeout Time allowed to stop and wait for the final result in dictation and voice mode.
 * If null, the engine sets the timeout based on how often it produces partial results.
 */
public data class AgentChatConfig(
    val systemPrompt: String = "Help the user operate the app with the available tools. " +
        "Check the active screen before dispatching an intent and respect denials.",
    val maxSteps: Int = 10,
    val approvalPolicy: AgentChatApprovalPolicy = AgentChatApprovalPolicy.Default,
    val voiceEnabled: Boolean = true,
    val voiceLanguageTag: String = "en",
    val voiceFinalTimeout: Duration? = null,
)

/**
 * Loads the chat module with `modules(AgentChatKore().koinModule)` during custom Koin startup.
 * If you also load modules discovered by Kore, exclude the
 * `com.keltam.kore.agent.ui.AgentChatKore` hint so manual startup loads the chat only once.
 */
@KoreModule
public class AgentChatKore
