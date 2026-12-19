package com.keltam.kore.sync

import com.keltam.kore.KoreInternalApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Para cada clave, el [Mutex] justo atiende las llamadas en el orden en que le piden turno.
 * Las llamadas con claves distintas pueden avanzar en paralelo. Cada llamada ejecuta su propio
 * bloque y obtiene su resultado o su excepción.
 *
 * Un segundo mutex protege el mapa y el contador de llamadas activas o en espera por entrada.
 * La espera por turno y el bloque ocurren fuera del mutex del mapa. La última llamada elimina
 * la entrada en una sección no cancelable, incluso si sale por cancelación o excepción.
 */
@KoreInternalApi
public class CallQueues {
    private class Entry {
        val mutex = Mutex()
        var users = 0
    }

    private val entriesMutex = Mutex()
    private val entries = mutableMapOf<Any, Entry>()

    /**
     * Espera el turno de [key] de forma cancelable y ejecuta [block] con el cerrojo adquirido.
     * La clave requiere igualdad estructural y debe conservar su igualdad y su hash mientras
     * la llamada está activa o en espera.
     *
     * La cola es no reentrante: si el bloque vuelve a llamar a [run] con una clave igual y
     * espera su resultado, queda esperando indefinidamente hasta que se cancela la espera.
     */
    public suspend fun <T> run(
        key: Any,
        block: suspend () -> T,
    ): T {
        val entry = entriesMutex.withLock {
            entries.getOrPut(key = key) { Entry() }.also { it.users++ }
        }
        try {
            return entry.mutex.withLock {
                currentCoroutineContext().ensureActive()
                block()
            }
        } finally {
            withContext(context = NonCancellable) {
                entriesMutex.withLock {
                    entry.users--
                    if (entry.users == 0) {
                        entries.remove(key = key)
                    }
                }
            }
        }
    }

    internal suspend fun entryCount(): Int = entriesMutex.withLock { entries.size }
}
