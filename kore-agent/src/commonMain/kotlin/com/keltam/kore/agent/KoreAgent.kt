package com.keltam.kore.agent

import com.keltam.kore.driver.KoreDriver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/** Llamada que la app puede autorizar antes de operar su interfaz. */
public data class KoreAgentToolCall(
    public val id: String,
    public val name: String,
    public val input: JsonObject,
)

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
    public data class User(
        public val text: String,
    ) : KoreAgentMessage

    /** Texto producido por el asistente. */
    public data class Assistant(
        public val text: String,
    ) : KoreAgentMessage

    /** Llamada y su estado actual. */
    public data class ToolCall(
        public val call: KoreAgentToolCall,
        public val status: KoreAgentToolStatus,
    ) : KoreAgentMessage

    /** Resultado que el agente devuelve al modelo. */
    public data class ToolResult(
        public val result: LlmBlock.ToolResult,
    ) : KoreAgentMessage

    /** Motivo por el que terminó un turno sin respuesta final. */
    public data class Error(
        public val message: String,
    ) : KoreAgentMessage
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
        require(value = maxSteps > 0) { "maxSteps debe ser mayor que cero" }
    }

    private val activeTurn = MutableStateFlow<Job?>(value = null)
    private val visibleMessages = MutableStateFlow<List<KoreAgentMessage>>(value = emptyList())
    private var history: List<LlmMessage> = emptyList()

    /** Texto, herramientas, resultados y errores que la app puede mostrar. */
    public val messages: StateFlow<List<KoreAgentMessage>> = visibleMessages.asStateFlow()

    /**
     * Envía [text] y espera a que termine el turno. Falla si ya hay un turno activo.
     * Los fallos del modelo o de la ejecución se publican en [messages].
     * Si se cancela antes de iniciar `kore_navigate`, `kore_back` o `kore_dispatch`, se omite la llamada.
     * Una vez iniciada, se espera y publica su resultado en [messages] antes de terminar el turno,
     * sin otra consulta al modelo. El despacho conserva su plazo del driver.
     */
    public suspend fun send(text: String): Unit = coroutineScope {
        val job = coroutineContext[Job]!!
        check(
            value = activeTurn.compareAndSet(
                expect = null,
                update = job,
            ),
        ) { "Ya hay un turno del agente en curso" }
        try {
            publish(message = KoreAgentMessage.User(text = text))
            runTurn(text = text)
        } catch (error: Exception) {
            if (error is CancellationException && !job.isActive) {
                finishInterruptedCalls(status = KoreAgentToolStatus.Cancelled)
                publish(message = KoreAgentMessage.Error(message = "Turno cancelado"))
                throw error
            }
            finishInterruptedCalls(status = KoreAgentToolStatus.Failed)
            publish(message = KoreAgentMessage.Error(message = error.message ?: "Falló el turno del agente"))
        } finally {
            activeTurn.compareAndSet(
                expect = job,
                update = null,
            )
        }
    }

    /**
     * Solicita la cancelación del turno activo. El historial conserva las tandas de herramientas
     * y sus resultados, con un error para cada llamada pendiente de la tanda interrumpida.
     * Las herramientas que modifican la app conservan la garantía de [send] una vez iniciadas.
     */
    public fun cancel() {
        activeTurn.value?.cancel()
    }

    private suspend fun runTurn(text: String) {
        val turn = prepareTurn(text = text)
        repeat(times = maxSteps) {
            ensureTurnActive()
            val response = llm.complete(
                request = LlmRequest(
                    system = system,
                    messages = turn.toList(),
                    tools = driver.tools(),
                ),
            )
            response.content.filterIsInstance<LlmBlock.Text>().forEach {
                publish(
                    message = KoreAgentMessage.Assistant(text = it.text),
                )
            }
            if (response.content.isNotEmpty()) {
                turn += LlmMessage(
                    role = LlmRole.Assistant,
                    content = response.content,
                )
            }
            if (resolveResponse(
                    turn = turn,
                    response = response,
                )
            ) {
                return
            }
        }
        ensureTurnActive()
        publish(message = KoreAgentMessage.Error(message = "El agente alcanzó el límite de pasos ($maxSteps)"))
    }

    private fun prepareTurn(text: String): MutableList<LlmMessage> {
        val turn = history.toMutableList()
        val textBlock = LlmBlock.Text(text = text)
        val last = turn.lastOrNull()
        if (last?.role == LlmRole.User) {
            // Los resultados deben quedar al principio del mensaje de usuario.
            turn[turn.lastIndex] = last.copy(content = last.content + textBlock)
        } else {
            turn += LlmMessage(
                role = LlmRole.User,
                content = listOf(element = textBlock),
            )
        }
        history = turn.toList()
        return turn
    }

    /** Consolida la respuesta con todos sus resultados e indica si termina el turno. */
    private suspend fun resolveResponse(
        turn: MutableList<LlmMessage>,
        response: LlmResponse,
    ): Boolean {
        val calls = response.content.filterIsInstance<LlmBlock.ToolUse>()
        val stopError = when (response.stopReason) {
            LlmStopReason.Refusal -> "El modelo rechazó el turno"
            LlmStopReason.MaxTokens -> "El modelo alcanzó el límite de tokens"
            LlmStopReason.Other -> "El modelo terminó el turno con un motivo desconocido"
            else -> null
        }
        val pause = response.stopReason == LlmStopReason.PauseTurn
        var failure: Exception? = null
        if (stopError != null || pause) {
            if (calls.isNotEmpty()) {
                val reason = stopError ?: "El modelo pausó el turno"
                val results = calls.map {
                    LlmBlock.ToolResult(
                        toolUseId = it.id,
                        content = "No se ejecutó: $reason",
                        isError = true,
                    )
                }
                turn += LlmMessage(
                    role = LlmRole.User,
                    content = results,
                )
                results.forEach { publish(message = KoreAgentMessage.ToolResult(result = it)) }
            }
        } else if (calls.isNotEmpty()) {
            val results = mutableListOf<LlmBlock.ToolResult>()
            failure = executeBatch(
                calls = calls,
                results = results,
            )
            turn += LlmMessage(
                role = LlmRole.User,
                content = results.toList(),
            )
        }
        history = turn.toList()
        if (failure != null) {
            throw failure
        }
        ensureTurnActive()
        if (stopError != null) {
            publish(message = KoreAgentMessage.Error(message = stopError))
        }
        if (stopError != null || response.stopReason == LlmStopReason.EndTurn) {
            return true
        }
        check(value = pause || calls.isNotEmpty()) { "El modelo indicó herramientas sin incluir llamadas" }
        return false
    }

    private suspend fun executeBatch(
        calls: List<LlmBlock.ToolUse>,
        results: MutableList<LlmBlock.ToolResult>,
    ): Exception? {
        var running: LlmBlock.ToolUse? = null
        try {
            for (call in calls) {
                results += execute(block = call) { running = call }
                running = null
            }
            return null
        } catch (error: Exception) {
            val cancelled = error is CancellationException && !currentCoroutineContext().isActive
            for (call in calls.drop(n = results.size)) {
                val message = when {
                    !cancelled -> "Tanda interrumpida por un error"
                    running === call -> "Cancelado durante la ejecución"
                    else -> "No se ejecutó: turno cancelado"
                }
                val result = LlmBlock.ToolResult(
                    toolUseId = call.id,
                    content = message,
                    isError = true,
                )
                results += result
                publish(message = KoreAgentMessage.ToolResult(result = result))
            }
            return error
        }
    }

    private suspend fun execute(
        block: LlmBlock.ToolUse,
        onRunning: () -> Unit,
    ): LlmBlock.ToolResult {
        ensureTurnActive()
        val call = KoreAgentToolCall(
            id = block.id,
            name = block.name,
            input = block.input,
        )
        val index = visibleMessages.value.size
        publish(
            message = KoreAgentMessage.ToolCall(
                call = call,
                status = KoreAgentToolStatus.Pending,
            ),
        )
        val allowed = beforeCall(call)
        ensureTurnActive()
        val result = if (allowed) {
            val json = if (call.name in appChangingTools) {
                // Comprueba la cancelación en Main antes de publicar Running y entrar al driver.
                val turnContext = currentCoroutineContext()
                withContext(context = NonCancellable) {
                    withContext(context = Dispatchers.Main.immediate) {
                        turnContext.ensureActive()
                        onRunning()
                        setCallStatus(
                            index = index,
                            call = call,
                            status = KoreAgentToolStatus.Running,
                        )
                        driver.call(
                            name = call.name,
                            argumentsJson = call.input,
                        )
                    }
                }
            } else {
                onRunning()
                setCallStatus(
                    index = index,
                    call = call,
                    status = KoreAgentToolStatus.Running,
                )
                driver.call(
                    name = call.name,
                    argumentsJson = call.input,
                )
            }
            LlmBlock.ToolResult(
                toolUseId = call.id,
                content = json.toString(),
                isError =
                    json is JsonObject && "error" in json,
            )
        } else {
            LlmBlock.ToolResult(
                toolUseId = call.id,
                content = "El usuario no permitió la herramienta",
                isError = true,
            )
        }
        setCallStatus(
            index = index,
            call = call,
            status = when {
                !allowed -> KoreAgentToolStatus.Denied
                result.isError -> KoreAgentToolStatus.Failed
                else -> KoreAgentToolStatus.Succeeded
            },
        )
        publish(message = KoreAgentMessage.ToolResult(result = result))
        return result
    }

    private fun publish(message: KoreAgentMessage) {
        visibleMessages.value += message
    }

    private fun setCallStatus(
        index: Int,
        call: KoreAgentToolCall,
        status: KoreAgentToolStatus,
    ) {
        visibleMessages.value = visibleMessages.value.toMutableList().apply {
            this[index] = KoreAgentMessage.ToolCall(
                call = call,
                status = status,
            )
        }
    }

    private fun finishInterruptedCalls(status: KoreAgentToolStatus) {
        visibleMessages.value = visibleMessages.value.map {
            if (it is KoreAgentMessage.ToolCall &&
                (it.status == KoreAgentToolStatus.Pending || it.status == KoreAgentToolStatus.Running)
            ) {
                it.copy(status = status)
            } else {
                it
            }
        }
    }

    private suspend fun ensureTurnActive() {
        currentCoroutineContext().ensureActive()
    }
}

private val appChangingTools = setOf("kore_navigate", "kore_back", "kore_dispatch")
