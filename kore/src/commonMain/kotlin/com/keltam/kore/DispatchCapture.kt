package com.keltam.kore

import com.keltam.kore.navigation.NavCommand
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Delay
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.Runnable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.ContinuationInterceptor
import kotlin.coroutines.CoroutineContext

internal data class DispatchEmissions(
    val effects: List<UiEffect> = emptyList(),
    val commands: List<NavCommand> = emptyList(),
)

private class NavigationCapture(
    val owner: KoreViewModel<*, *, *>,
    val emissions: MutableStateFlow<DispatchEmissions>,
) : AbstractCoroutineContextElement(key = Key) {
    companion object Key : CoroutineContext.Key<NavigationCapture>
}

/** Mantiene la captura activa de un único ViewModel durante cada tramo de ejecución. */
internal class DispatchCapture(
    private val owner: KoreViewModel<*, *, *>,
) {
    // Se instala solo mientras se ejecuta un tramo de la corrutina en main. Otros intents pueden
    // avanzar mientras este está suspendido sin que se mezclen sus emisiones.
    private var dispatchCapture: MutableStateFlow<DispatchEmissions>? = null

    private open inner class CapturingDispatcher(
        private val main: CoroutineDispatcher,
        private val capture: MutableStateFlow<DispatchEmissions>,
    ) : CoroutineDispatcher() {
        override fun dispatch(
            context: CoroutineContext,
            block: Runnable,
        ) {
            val wrapped = Runnable { withDispatchCapture(capture = capture) { block.run() } }
            if (main.isDispatchNeeded(context = context)) {
                main.dispatch(
                    context = context,
                    block = wrapped,
                )
            } else {
                wrapped.run()
            }
        }
    }

    inline fun <T> withDispatchCapture(
        capture: MutableStateFlow<DispatchEmissions>?,
        block: () -> T,
    ): T {
        val previous = dispatchCapture
        dispatchCapture = capture
        try {
            return block()
        } finally {
            dispatchCapture = previous
        }
    }

    // Delega los temporizadores para conservar el reloj virtual del dispatcher de test.
    @OptIn(InternalCoroutinesApi::class)
    private inner class CapturingDelayDispatcher(
        main: CoroutineDispatcher,
        delay: Delay,
        capture: MutableStateFlow<DispatchEmissions>,
    ) : CapturingDispatcher(
        main = main,
        capture = capture,
    ),
        Delay by delay

    fun record(effect: UiEffect) {
        dispatchCapture?.update { it.copy(effects = it.effects + effect) }
    }

    fun navigation(context: CoroutineContext) = context[NavigationCapture]?.takeIf { it.owner === owner }?.emissions

    @OptIn(InternalCoroutinesApi::class)
    suspend fun actionContext(capture: MutableStateFlow<DispatchEmissions>): CoroutineContext {
        val main = currentCoroutineContext()[ContinuationInterceptor] as CoroutineDispatcher
        val dispatcher = if (main is Delay) {
            CapturingDelayDispatcher(
                main = main,
                delay = main,
                capture = capture,
            )
        } else {
            CapturingDispatcher(
                main = main,
                capture = capture,
            )
        }
        return dispatcher + NavigationCapture(
            owner = owner,
            emissions = capture,
        )
    }
}
