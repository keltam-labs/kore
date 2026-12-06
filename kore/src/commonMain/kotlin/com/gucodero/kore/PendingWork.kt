package com.gucodero.kore

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/**
 * Cuenta el trabajo en curso de un dueño para saber cuándo queda ocioso. En [KoreViewModel] cuenta sus intents:
 * cada uno desde que se envía hasta que termina su corrutina, con lo que esta lanzó dentro
 * (`coroutineScope { launch { } }`, `awaitAll`). No cuenta lo lanzado aparte en el `viewModelScope`, como una
 * suscripción de larga vida, que no termina nunca.
 *
 * En producción solo cuenta: nada espera por él. Los tests esperan a que el ViewModel quede ocioso antes de afirmar.
 */
public class PendingWork {

    private val count = MutableStateFlow(0)

    /** Si no queda trabajo en curso. */
    public val isIdle: Boolean get() = count.value == 0

    /** Empieza un trabajo. Cada [begin] se cierra con un [end]. */
    internal fun begin(): Unit = count.update { it + 1 }

    /** Termina un trabajo empezado con [begin]. */
    internal fun end(): Unit = count.update { it - 1 }

    /** Suspende hasta que no quede trabajo en curso. */
    public suspend fun awaitIdle() {
        count.first { it == 0 }
    }

    init {
        @OptIn(KoreInternalApi::class)
        observer?.invoke(this)
    }

    public companion object {
        /**
         * Se entera de cada [PendingWork] que se crea. Lo instala un entorno de test para esperar a los ViewModels
         * que el test construyó; en producción es `null`.
         */
        @KoreInternalApi
        public var observer: ((PendingWork) -> Unit)? = null
    }
}

/** Lo que tiene trabajo en curso que se puede esperar, como [KoreViewModel]. */
public interface PendingWorkOwner {
    public val pendingWork: PendingWork
}
