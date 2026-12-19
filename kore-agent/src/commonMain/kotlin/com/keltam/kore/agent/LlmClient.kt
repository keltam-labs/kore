package com.keltam.kore.agent

import com.keltam.kore.driver.KoreTool
import kotlinx.serialization.json.JsonObject

/** Cliente de un modelo conversacional que admite herramientas. */
public fun interface LlmClient {
    /** Pide la siguiente respuesta del asistente. */
    public suspend fun complete(request: LlmRequest): LlmResponse
}

/** Instrucciones de sistema, historial y herramientas disponibles para una petición. */
public data class LlmRequest(
    public val system: String,
    public val messages: List<LlmMessage>,
    public val tools: List<KoreTool>,
)

/** Mensaje de la conversación con sus bloques en orden. */
public data class LlmMessage(
    public val role: LlmRole,
    public val content: List<LlmBlock>,
)

/** Autor de un mensaje enviado al modelo. */
public enum class LlmRole {
    User,
    Assistant,
}

/** Contenido de un mensaje enviado o recibido. */
public sealed interface LlmBlock {
    /** Texto visible. */
    public data class Text(
        public val text: String,
    ) : LlmBlock {
        internal var originalJson: JsonObject? = null
    }

    /** Llamada del asistente con un identificador y argumentos JSON. */
    public data class ToolUse(
        public val id: String,
        public val name: String,
        public val input: JsonObject,
    ) : LlmBlock {
        internal var originalJson: JsonObject? = null
    }

    /** Resultado de una llamada, identificado por el ID que asignó el modelo. */
    public data class ToolResult(
        public val toolUseId: String,
        public val content: String,
        public val isError: Boolean,
    ) : LlmBlock

    /** Bloque propio del proveedor que se devuelve íntegro en el historial. */
    public data class Opaque(
        public val json: JsonObject,
    ) : LlmBlock
}

/** Motivo por el que el modelo dejó de generar contenido. */
public enum class LlmStopReason {
    EndTurn,
    ToolUse,
    MaxTokens,
    PauseTurn,
    Refusal,
    Other,
}

/** Bloques completos del asistente y motivo de parada. */
public data class LlmResponse(
    public val content: List<LlmBlock>,
    public val stopReason: LlmStopReason,
)
