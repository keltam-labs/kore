package com.keltam.kore

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.receiveAsFlow
import kotlin.concurrent.Volatile
import kotlin.reflect.KClass

/**
 * Los errores de un intent (o de algo lanzado en el `viewModelScope` de un `KoreViewModel`) que nadie atrapó.
 *
 * El runtime atrapa estos errores para que un fallo no tumbe la app ni deje de procesar los intents siguientes, y
 * los entrega aquí. La app los recibe por dos caminos:
 *
 * - El registro: cada error se registra una vez. Mientras la app no llame a [install], el registro por defecto
 *   imprime la traza (`printStackTrace()`), así que un error nunca desaparece sin dejar rastro. [install] lo
 *   reemplaza por una función propia (un reporte de fallos, un log) y se llama una vez, al arrancar; [uninstall]
 *   vuelve al registro por defecto. Un error que llega dos veces seguidas se registra una sola vez: si falla el
 *   despacho de un intent a `main` (por ejemplo, porque falta `Dispatchers.Main`), coroutines entrega el mismo error a
 *   la corrutina del intent y al lector de la cola, y los dos llegan aquí. Por eso también la misma instancia lanzada
 *   dos veces seguidas (un `object`, una excepción guardada) se registra una vez; si entre las dos llega otro error,
 *   se registra cada vez.
 * - [collect]: para mostrarlos en la UI. El canal es *conflated* a propósito: sin red fallan varias pantallas a la
 *   vez y solo interesa el último error. Un `collect` tardío recibe solo el último error pendiente. Cada error llega
 *   a un solo colector (ver [collect]).
 *
 * Se usa desde cualquier hilo (es una de las excepciones a la regla de hilos de `KoreViewModel`): los errores llegan
 * de los intents, del `viewModelScope` y de las señales, cada uno desde su hilo. Por eso el registro instalado puede
 * llamarse desde cualquier hilo, y desde dos a la vez con dos errores distintos.
 */
public object UncaughtIntentErrors {
    private val errors = Channel<Throwable>(capacity = Channel.CONFLATED)

    /**
     * El registro que se usa mientras la app no instale uno: imprime la traza. Es interno y variable solo para que los
     * tests comprueben que un error llega a él sin llenar la salida de trazas.
     */
    @Volatile
    internal var defaultRecorder: (Throwable) -> Unit = { it.printStackTrace() }

    /** El registro que instaló la app, o `null` si se usa [defaultRecorder]. */
    @Volatile
    private var installedRecorder: ((Throwable) -> Unit)? = null

    /**
     * La huella del último registrado, para no registrar dos veces el error que coroutines entrega dos veces (ver el
     * KDoc del objeto). Es una huella y no el error para que la deduplicación no retenga su objeto (con su traza y lo
     * que esta alcance) hasta el siguiente fallo; en código común no hay `WeakReference`. El canal de [collect] sí
     * guarda el último error pendiente hasta que alguien lo colecta o se llama a [uninstall]. Es un `MutableStateFlow`
     * por su `getAndUpdate` atómico: el mismo error informado desde dos hilos a la vez se registra una sola vez.
     */
    private val lastRecorded = MutableStateFlow<ErrorFingerprint?>(value = null)

    /** Registra desde ahora cada error con [recorder], en lugar de imprimir su traza. Lo llama la app al arrancar. */
    public fun install(recorder: (Throwable) -> Unit) {
        installedRecorder = recorder
    }

    /**
     * Deja el objeto como al arrancar: con el registro por defecto, que imprime la traza, sin huella y sin un error
     * pendiente en el canal. Es un singleton, así que los tests que lo instalan lo llaman al terminar para no pasarle
     * su estado al siguiente.
     */
    public fun uninstall() {
        installedRecorder = null
        lastRecorded.value = null
        errors.tryReceive()
    }

    /** Reporta un error del host al mismo canal que usan los intents. */
    @KoreInternalApi
    public fun reportNavigationError(error: Throwable): Unit = report(error = error)

    internal fun report(error: Throwable) {
        record(error = error)
        errors.trySend(element = error)
    }

    /**
     * Entrega a [onError] cada error pendiente hasta que se cancele quien llama. Lo llama la app (o su capa de UI)
     * para mostrar los errores; el registro ([install]) los recibe igual, se llame o no.
     *
     * Hay un solo flujo de errores: con dos colectores activos, cada error llega a uno solo. La app colecta en un solo
     * lugar (la raíz de su UI) y, si tiene varias ventanas, reparte el error desde ahí.
     */
    public suspend fun collect(onError: suspend (Throwable) -> Unit) {
        errors.receiveAsFlow().collect { onError(it) }
    }

    /** Leer la huella anterior y guardar la nueva es un solo paso: dos hilos no pueden ver los dos la anterior. */
    private fun record(error: Throwable) {
        val recorder = installedRecorder ?: defaultRecorder
        val fingerprint = error.fingerprint()
        if (lastRecorded.getAndUpdate { fingerprint } == fingerprint) {
            return
        }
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

    private fun Throwable.fingerprint() = ErrorFingerprint(
        type = this::class,
        message = message,
        hash = hashCode(),
    )
}
