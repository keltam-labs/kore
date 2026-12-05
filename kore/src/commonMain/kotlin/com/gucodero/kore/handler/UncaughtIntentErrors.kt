package com.gucodero.kore.handler

import kotlin.concurrent.Volatile
import kotlin.reflect.KClass
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * Los errores de un intent (o de algo lanzado en el `viewModelScope` de un `KoreViewModel`) que nadie atrapó.
 *
 * Sin esto, una excepción dentro de un `viewModelScope.launch` escaparía de la corrutina y acabaría en el manejador
 * por defecto de la plataforma (en la web, la consola) sin que el usuario viera nada. La app los recibe por dos
 * caminos:
 *
 * - [install]: una función que registra cada error (en un reporte de fallos, en un log). Se llama una vez, al
 *   arrancar. Un error que llega dos veces seguidas por dos caminos se registra una sola vez.
 * - [collect]: para mostrarlos en la UI. El canal es *conflated* a propósito: sin red fallan varias pantallas a la
 *   vez y solo interesa el último error.
 */
public object UncaughtIntentErrors {

    private val errors = Channel<Throwable>(Channel.CONFLATED)

    @Volatile
    private var recorder: ((Throwable) -> Unit)? = null

    /**
     * La huella del último registrado. Es una huella y no el error para no retener su objeto (con su traza y lo que
     * esta alcance) hasta el siguiente fallo; en código común no hay `WeakReference`.
     */
    @Volatile
    private var lastRecorded: ErrorFingerprint? = null

    /** Registra desde ahora cada error con [recorder]. */
    public fun install(recorder: (Throwable) -> Unit) {
        this.recorder = recorder
    }

    /**
     * Deja el objeto como al arrancar: sin registro instalado, sin huella y sin un error pendiente en el canal. Es un
     * singleton, así que los tests que lo instalan lo llaman al terminar para no pasarle su estado al siguiente.
     */
    public fun uninstall() {
        recorder = null
        lastRecorded = null
        errors.tryReceive()
    }

    public fun report(error: Throwable) {
        record(error)
        errors.trySend(error)
    }

    public suspend fun collect(onError: suspend (Throwable) -> Unit) {
        errors.receiveAsFlow().collect { onError(it) }
    }

    private fun record(error: Throwable) {
        val recorder = recorder ?: return
        val fingerprint = error.fingerprint()
        if (fingerprint == lastRecorded) return
        lastRecorded = fingerprint
        recorder(error)
    }

    /**
     * Lo que identifica a un error sin retenerlo: su tipo, su mensaje y su hash. Dos errores distintos solo coinciden
     * si son del mismo tipo, con el mismo mensaje y el mismo hash, y llegan uno detrás del otro.
     */
    private data class ErrorFingerprint(
        val type: KClass<out Throwable>,
        val message: String?,
        val hash: Int,
    )

    private fun Throwable.fingerprint() = ErrorFingerprint(type = this::class, message = message, hash = hashCode())
}
