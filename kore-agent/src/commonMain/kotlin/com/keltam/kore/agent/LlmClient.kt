package com.keltam.kore.agent

import com.keltam.kore.driver.KoreTool
import kotlinx.serialization.json.JsonObject

/** Client for a conversational model that supports tools. */
public fun interface LlmClient {
    /** Requests the next assistant response. */
    public suspend fun complete(request: LlmRequest): LlmResponse
}

/** System instructions, history and tools available for a request. */
public data class LlmRequest(
    public val system: String,
    public val messages: List<LlmMessage>,
    public val tools: List<KoreTool>,
)

/** Conversation message with its blocks in order. */
public data class LlmMessage(
    public val role: LlmRole,
    public val content: List<LlmBlock>,
)

/** Author of a message sent to the model. */
public enum class LlmRole {
    User,
    Assistant,
}

/** Content of a sent or received message. */
public sealed interface LlmBlock {
    /** Visible text. */
    public data class Text(
        public val text: String,
    ) : LlmBlock {
        internal var originalJson: JsonObject? = null
    }

    /** Assistant call with an ID and JSON arguments. */
    public data class ToolUse(
        public val id: String,
        public val name: String,
        public val input: JsonObject,
    ) : LlmBlock {
        internal var originalJson: JsonObject? = null
    }

    /** Call result identified by the ID the model assigned. */
    public data class ToolResult(
        public val toolUseId: String,
        public val content: String,
        public val isError: Boolean,
    ) : LlmBlock

    /** Provider-specific block returned unchanged in the history. */
    public data class Opaque(
        public val json: JsonObject,
    ) : LlmBlock
}

/** Reason the model stopped generating content. */
public enum class LlmStopReason {
    EndTurn,
    ToolUse,
    MaxTokens,
    PauseTurn,
    Refusal,
    Other,
}

/** Complete assistant blocks and stop reason. */
public data class LlmResponse(
    public val content: List<LlmBlock>,
    public val stopReason: LlmStopReason,
)
