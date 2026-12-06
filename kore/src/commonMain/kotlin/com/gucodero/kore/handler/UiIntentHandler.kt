package com.gucodero.kore.handler

import com.gucodero.kore.DispatcherProvider
import com.gucodero.kore.KoreDispatchers
import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.PendingWork
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.Channel.Factory.BUFFERED
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/** Interfaz marcadora para los intents: lo que la UI le pide al ViewModel. */
public interface UiIntent

/**
 * Cómo se manejan los intents.
 *
 * @param I los intents.
 */
public interface UiIntentHandler<I : UiIntent> {

    /** Ejecuta este intent. */
    public fun I.exec()

    /** Ejecuta [intent]. */
    public fun execUiIntent(intent: I)

    /**
     * Empieza a atender los intents en [scope]: cada uno con [handle], en su propia corrutina. Se llama una sola vez
     * por handler: `KoreViewModel` lo hace al construirse. Una segunda llamada falla con [IllegalStateException], en
     * vez de arrancar otro lector que se reparta los intents con el primero.
     */
    @KoreInternalApi
    public fun initialize(scope: CoroutineScope, handle: suspend (intent: I) -> Unit)
}

/**
 * La implementación por defecto de [UiIntentHandler]. Un intent nuevo cancela al anterior que siga leyéndose de la
 * cola (`collectLatest`), pero no al que ya se está ejecutando: cada uno corre en su corrutina.
 *
 * @param pendingWork cuenta cada intent desde que se envía hasta que termina su corrutina.
 * @param dispatchers lee la cola en `default` y ejecuta cada intent en `main`.
 */
private class DefaultIntentHandler<I : UiIntent>(
    private val pendingWork: PendingWork?,
    private val dispatchers: DispatcherProvider,
) : UiIntentHandler<I> {

    private val _intent = Channel<I>(BUFFERED)

    /** Si ya se llamó a [initialize]. Es un `MutableStateFlow` por su `compareAndSet` atómico. */
    private val started = MutableStateFlow(false)

    override fun execUiIntent(intent: I) {
        pendingWork?.begin()
        if (_intent.trySend(intent).isFailure) pendingWork?.end()
    }

    override fun I.exec() {
        execUiIntent(this)
    }

    @KoreInternalApi
    override fun initialize(scope: CoroutineScope, handle: suspend (intent: I) -> Unit) {
        check(started.compareAndSet(expect = false, update = true)) {
            "Este UiIntentHandler ya atiende intents: initialize se llama una sola vez"
        }
        scope.launch(dispatchers.default) {
            _intent.receiveAsFlow().collectLatest { intent ->
                scope.launch(dispatchers.main) {
                    try {
                        handle(intent)
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (error: Throwable) {
                        UncaughtIntentErrors.report(error)
                    }
                }.invokeOnCompletion { pendingWork?.end() }
            }
        }
    }
}

/**
 * Crea un [UiIntentHandler].
 *
 * @param pendingWork si se da, cuenta los intents en curso: cada uno desde que se envía hasta que termina su
 *   corrutina, con lo que lanzó dentro.
 * @param dispatchers dónde lee la cola y ejecuta cada intent; por defecto, [KoreDispatchers.provider].
 */
public fun <I : UiIntent> uiIntentHandler(
    pendingWork: PendingWork? = null,
    dispatchers: DispatcherProvider = KoreDispatchers.provider,
): UiIntentHandler<I> = DefaultIntentHandler(pendingWork, dispatchers)
