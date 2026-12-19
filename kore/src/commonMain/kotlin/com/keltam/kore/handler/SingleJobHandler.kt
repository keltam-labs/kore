package com.keltam.kore.handler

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
 *
 * Se invoca desde `main`, como todo lo que cambia el ViewModel (la regla de hilos de `KoreViewModel`), así que el
 * trabajo activo no se sincroniza: dos hilos a la vez podrían dejar dos trabajos activos. `condition` y `onStart`
 * empiezan a correr en el hilo que invoca, sin despachar; `block`, en el dispatcher de [coroutineScope].
 */
public class SingleJobHandler(
    private val coroutineScope: CoroutineScope,
) {
    private var job: Job? = null

    /**
     * Cancela el trabajo anterior y agenda [block]. Lo llama el ViewModel de la app, desde `main`.
     *
     * @param condition si devuelve `false`, el trabajo termina sin correr [onStart] ni [block]. Se evalúa después de
     *   cancelar el trabajo anterior, así que con `false` no queda ningún trabajo activo: también se descarta la
     *   búsqueda pendiente.
     * @param onStart corre enseguida, antes del debounce: por ejemplo, encender la carga.
     * @param debounce cuánto espera, después de [onStart], antes de correr [block].
     * @param block el trabajo; una invocación posterior lo cancela si todavía no terminó.
     */
    public operator fun invoke(
        condition: suspend () -> Boolean = { true },
        onStart: suspend () -> Unit = {},
        debounce: Duration = 350.milliseconds,
        block: suspend () -> Unit,
    ) {
        job?.cancel()
        job = coroutineScope.launch(start = CoroutineStart.UNDISPATCHED) {
            if (!condition()) {
                return@launch
            }
            onStart()
            delay(duration = debounce)
            block()
        }
    }
}

/** Crea un [SingleJobHandler] atado al ciclo de vida del ViewModel. */
public fun ViewModel.singleJobHandler(): SingleJobHandler = SingleJobHandler(coroutineScope = viewModelScope)
