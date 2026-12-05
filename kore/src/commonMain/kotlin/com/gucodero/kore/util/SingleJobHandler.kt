package com.gucodero.kore.util

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

/**
 * Ejecuta un único trabajo activo por vez dentro de un [CoroutineScope].
 *
 * Cada invocación nueva cancela la anterior, incluido su debounce pendiente, y agenda solo la última. Sirve para
 * búsquedas desde un ViewModel: `onStart` actualiza el estado de carga enseguida y `block` corre después del
 * debounce.
 */
public class SingleJobHandler(
    private val coroutineScope: CoroutineScope,
) {
    private var job: Job? = null

    public operator fun invoke(
        condition: suspend () -> Boolean = { true },
        onStart: suspend () -> Unit = {},
        duration: Duration = 350.milliseconds,
        block: suspend () -> Unit,
    ) {
        job?.cancel()
        job = coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (!condition()) return@launch
            onStart()
            delay(duration)
            block()
        }
    }
}

/** Crea un [SingleJobHandler] atado al ciclo de vida del ViewModel. */
public fun ViewModel.singleJobHandler(): SingleJobHandler = SingleJobHandler(coroutineScope = viewModelScope)
