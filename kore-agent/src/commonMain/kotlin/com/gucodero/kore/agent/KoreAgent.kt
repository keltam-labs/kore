package com.gucodero.kore.agent

import com.gucodero.kore.driver.KoreDriver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.JsonObject

/** Llamada que la app puede autorizar antes de operar su interfaz. */
public data class KoreAgentToolCall(public val id: String, public val name: String, public val input: JsonObject)

/** Estado de una herramienta en la conversación visible. */
public enum class KoreAgentToolStatus {
    Pending,
    Running,
    Succeeded,
    Failed,
    Denied,
    Cancelled,
}

/** Entrada de la conversación visible para la app. */
public sealed interface KoreAgentMessage {
    /** Texto enviado por el usuario. */
    public data class User(public val text: String) : KoreAgentMessage

    /** Texto producido por el asistente. */
    public data class Assistant(public val text: String) : KoreAgentMessage

    /** Llamada y su estado actual. */
    public data class ToolCall(public val call: KoreAgentToolCall, public val status: KoreAgentToolStatus) : KoreAgentMessage

    /** Resultado que el agente devuelve al modelo. */
    public data class ToolResult(public val result: LlmBlock.ToolResult) : KoreAgentMessage

    /** Motivo por el que terminó un turno sin respuesta final. */
    public data class Error(public val message: String) : KoreAgentMessage
}

/**
 * Mantiene una conversación y ejecuta las herramientas del [driver] en orden.
 *
 * @param system instrucciones de sistema para el modelo.
 * @param maxSteps máximo de respuestas del modelo por turno.
 * @param beforeCall permiso de la app para cada llamada, antes de pasarla al driver.
 */
public class KoreAgent(
    private val driver: KoreDriver,
    private val llm: LlmClient,
    private val system: String,
    private val maxSteps: Int = 10,
    private val beforeCall: suspend (KoreAgentToolCall) -> Boolean = { true },
) {
    init {
        require(maxSteps > 0) { "maxSteps debe ser mayor que cero" }
    }

    private val activeTurn = MutableStateFlow<Job?>(null)
    private val visibleMessages = MutableStateFlow<List<KoreAgentMessage>>(emptyList())
    private var history: List<LlmMessage> = emptyList()

    /** Texto, herramientas, resultados y errores que la app puede mostrar. */
    public val messages: StateFlow<List<KoreAgentMessage>> = visibleMessages.asStateFlow()

    /**
     * Envía [text] y espera a que termine el turno. Falla si ya hay un turno activo.
     * Los fallos del modelo o de la ejecución se publican en [messages].
     */
    public suspend fun send(text: String): Unit = coroutineScope {
        val job = coroutineContext[Job]!!
        check(activeTurn.compareAndSet(null, job)) { "Ya hay un turno del agente en curso" }
        try {
            publish(KoreAgentMessage.User(text))
            runTurn(text)
        } catch (error: CancellationException) {
            finishInterruptedCalls(KoreAgentToolStatus.Cancelled)
            publish(KoreAgentMessage.Error("Turno cancelado"))
            throw error
        } catch (error: Exception) {
            finishInterruptedCalls(KoreAgentToolStatus.Failed)
            publish(KoreAgentMessage.Error(error.message ?: "Falló el turno del agente"))
        } finally {
            activeTurn.compareAndSet(job, null)
        }
    }

    /**
     * Solicita la cancelación del turno activo. El historial conserva los turnos confirmados.
     * Las acciones ya realizadas en la app conservan su efecto.
     */
    public fun cancel() {
        activeTurn.value?.cancel()
    }

    private suspend fun runTurn(text: String) {
        // El turno se prepara aparte del historial confirmado. Así se puede retirar incluso si
        // la cancelación llega entre dos llamadas o mientras el proveedor tiene el turno pausado.
        val turn = (history + LlmMessage(LlmRole.User, listOf(LlmBlock.Text(text)))).toMutableList()
        repeat(maxSteps) {
            ensureTurnActive()
            val response = llm.complete(LlmRequest(system, turn.toList(), driver.tools()))
            ensureTurnActive()
            response.content.filterIsInstance<LlmBlock.Text>().forEach { publish(KoreAgentMessage.Assistant(it.text)) }
            val calls = response.content.filterIsInstance<LlmBlock.ToolUse>()
            when {
                response.stopReason == LlmStopReason.Refusal -> {
                    if (calls.isEmpty()) history = turn + LlmMessage(LlmRole.Assistant, response.content)
                    publish(KoreAgentMessage.Error("El modelo rechazó el turno"))
                    return
                }
                response.stopReason == LlmStopReason.MaxTokens && calls.isNotEmpty() -> {
                    publish(KoreAgentMessage.Error("El modelo alcanzó el límite de tokens con llamadas a herramientas"))
                    return
                }
            }
            turn += LlmMessage(LlmRole.Assistant, response.content)
            if (response.stopReason == LlmStopReason.PauseTurn) return@repeat

            if (calls.isNotEmpty()) {
                val results = calls.map { execute(it) }
                turn += LlmMessage(LlmRole.User, results)
            }
            when (response.stopReason) {
                LlmStopReason.EndTurn -> {
                    ensureTurnActive()
                    history = turn.toList()
                    return
                }
                LlmStopReason.ToolUse -> check(calls.isNotEmpty()) { "El modelo indicó herramientas sin incluir llamadas" }
                LlmStopReason.MaxTokens -> {
                    history = turn.toList()
                    publish(KoreAgentMessage.Error("El modelo alcanzó el límite de tokens"))
                    return
                }
                else -> {
                    publish(KoreAgentMessage.Error("El modelo terminó el turno con un motivo desconocido"))
                    return
                }
            }
        }
        ensureTurnActive()
        // El último mensaje de usuario contiene los resultados de un lote completo.
        if (turn.last().role == LlmRole.User) history = turn.toList()
        publish(KoreAgentMessage.Error("El agente alcanzó el límite de pasos ($maxSteps)"))
    }

    private suspend fun execute(block: LlmBlock.ToolUse): LlmBlock.ToolResult {
        ensureTurnActive()
        val call = KoreAgentToolCall(block.id, block.name, block.input)
        val index = visibleMessages.value.size
        publish(KoreAgentMessage.ToolCall(call, KoreAgentToolStatus.Pending))
        val allowed = beforeCall(call)
        ensureTurnActive()
        val result = if (allowed) {
            setCallStatus(index, call, KoreAgentToolStatus.Running)
            val json = driver.call(call.name, call.input)
            LlmBlock.ToolResult(call.id, json.toString(), json is JsonObject && "error" in json)
        } else {
            LlmBlock.ToolResult(call.id, "El usuario no permitió la herramienta", true)
        }
        setCallStatus(index, call, when {
            !allowed -> KoreAgentToolStatus.Denied
            result.isError -> KoreAgentToolStatus.Failed
            else -> KoreAgentToolStatus.Succeeded
        })
        publish(KoreAgentMessage.ToolResult(result))
        return result
    }

    private fun publish(message: KoreAgentMessage) {
        visibleMessages.value += message
    }

    private fun setCallStatus(index: Int, call: KoreAgentToolCall, status: KoreAgentToolStatus) {
        visibleMessages.value = visibleMessages.value.toMutableList().apply {
            this[index] = KoreAgentMessage.ToolCall(call, status)
        }
    }

    private fun finishInterruptedCalls(status: KoreAgentToolStatus) {
        visibleMessages.value = visibleMessages.value.map {
            if (it is KoreAgentMessage.ToolCall &&
                (it.status == KoreAgentToolStatus.Pending || it.status == KoreAgentToolStatus.Running)
            ) it.copy(status = status) else it
        }
    }

    private suspend fun ensureTurnActive() {
        currentCoroutineContext().ensureActive()
    }
}
