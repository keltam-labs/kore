package com.keltam.kore.handler

import com.keltam.kore.DispatcherProvider
import com.keltam.kore.KoreDispatchers
import com.keltam.kore.KoreInternalApi
import com.keltam.kore.PendingWork
import com.keltam.kore.UiIntent
import com.keltam.kore.UncaughtIntentErrors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.Channel.Factory.UNLIMITED
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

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
    public fun initialize(
        scope: CoroutineScope,
        handle: suspend (intent: I) -> Unit,
    )
}

/**
 * La implementación por defecto de [UiIntentHandler]. Lanza una corrutina por intent, en el orden en que llegan: un
 * intent nuevo no cancela ni espera a los anteriores, aunque sigan suspendidos.
 *
 * Un error que la acción no atrapa va a [UncaughtIntentErrors], también una `CancellationException` que no viene de
 * cancelar la corrutina del intent (la de un `withTimeout` que vence dentro de la acción). La cancelación del intent,
 * en cambio, no es un error.
 *
 * La cola no tiene tope: ninguna ráfaga de intents se descarta, aunque llegue antes de que el lector arranque. Solo se
 * descartan los intents de una cola cancelada: al cancelarse el scope, la cola se cancela con él, y los intents que
 * seguían en ella no se ejecutan, pero cierran su cuenta en [pendingWork], igual que los que se envíen después, que
 * ya no entran.
 *
 * @param pendingWork cuenta cada intent desde que se envía hasta que termina su corrutina o se descarta.
 * @param dispatchers lee la cola y ejecuta cada intent en `main`.
 */
internal class DefaultIntentHandler<I : UiIntent>(
    private val pendingWork: PendingWork?,
    private val dispatchers: DispatcherProvider,
) : UiIntentHandler<I> {
    /** Un intent que la cola descarta sin entregar (al cancelarse) cierra aquí el `begin` de [execUiIntent]. */
    private val intentChannel = Channel<
        suspend (
            suspend (I) -> Unit,
        ) -> Unit,
    >(
        capacity = UNLIMITED,
        onUndeliveredElement = { pendingWork?.end() },
    )

    /** Si ya se llamó a [initialize]. Es un `MutableStateFlow` por su `compareAndSet` atómico. */
    private val started = MutableStateFlow(value = false)

    override fun execUiIntent(intent: I) = enqueue { intent }

    internal fun enqueue(intent: suspend () -> I) = enqueueWork { handle -> handle(intent()) }

    internal fun enqueueWork(work: suspend (suspend (I) -> Unit) -> Unit) {
        pendingWork?.begin()
        // Sin tope, trySend solo falla con la cola cancelada, y entonces no llama a onUndeliveredElement: la cuenta
        // se cierra aquí.
        if (intentChannel.trySend(element = work).isFailure) {
            pendingWork?.end()
        }
    }

    override fun I.exec() {
        execUiIntent(intent = this)
    }

    @KoreInternalApi
    override fun initialize(
        scope: CoroutineScope,
        handle: suspend (intent: I) -> Unit,
    ) {
        check(
            value = started.compareAndSet(
                expect = false,
                update = true,
            ),
        ) {
            "Este UiIntentHandler ya atiende intents: initialize se llama una sola vez"
        }
        scope
            .launch(context = dispatchers.main) {
                for (intent in intentChannel) {
                    scope
                        .launch(context = dispatchers.main) {
                            try {
                                intent(handle)
                            } catch (cancellation: CancellationException) {
                                // Solo se relanza la cancelación de esta corrutina. Si sigue activa, la excepción vino de
                                // otra parte (un withTimeout que venció, un await sobre un Deferred cancelado): es un error
                                // de la acción, y relanzarla terminaría el intent como cancelado, sin dejar rastro.
                                if (!isActive) {
                                    throw cancellation
                                }
                                UncaughtIntentErrors.report(error = cancellation)
                            } catch (error: Throwable) {
                                UncaughtIntentErrors.report(error = error)
                            }
                        }.invokeOnCompletion { pendingWork?.end() }
                }
            }.invokeOnCompletion {
                // También si el lector se cancela antes de empezar: los intents que quedan se descartan y cierran su
                // cuenta.
                intentChannel.cancel()
            }
    }
}

/**
 * Crea un [UiIntentHandler].
 *
 * @param pendingWork si se da (el de un [com.keltam.kore.PendingWorkOwner]), cuenta los intents en curso: cada uno
 *   desde que se envía hasta que termina su corrutina, con lo que lanzó dentro, o hasta que se descarta porque el scope
 *   se canceló.
 * @param dispatchers su `main` es donde lee la cola y ejecuta cada intent; por defecto, [KoreDispatchers.provider].
 */
public fun <I : UiIntent> uiIntentHandler(
    pendingWork: PendingWork? = null,
    dispatchers: DispatcherProvider = KoreDispatchers.provider,
): UiIntentHandler<I> = DefaultIntentHandler(
    pendingWork = pendingWork,
    dispatchers = dispatchers,
)
