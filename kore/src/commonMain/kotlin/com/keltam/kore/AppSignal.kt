package com.keltam.kore

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Un bus de señales global, por clave: para avisar algo entre pantallas que no se conocen (la sesión venció, se
 * guardó un registro que otra lista muestra). Es para casos especiales: lo normal es que la UI y el ViewModel se
 * hablen por intents, efectos y substates.
 *
 * Es una difusión: cada señal llega a todos los oyentes suscritos a su clave en el momento de enviarla, y una señal
 * que nadie escucha se descarta. Es a propósito: esos avisos valen para quien está en pantalla cuando ocurren. Si se
 * guardaran hasta que alguien escuchara, la primera pantalla que se abriera después recibiría un aviso viejo que ya
 * no le toca (un «la sesión venció» de hace rato), y con varias pantallas escuchando la misma clave solo una lo
 * recibiría.
 *
 * Cada oyente recibe las señales en orden y de a una: la siguiente espera a que el listener termine con la
 * anterior, sin cancelarlo. Un error del listener va a [UncaughtIntentErrors] y el oyente sigue escuchando las
 * siguientes. Un oyente lento no frena a los demás: sus señales pendientes esperan en un búfer propio, sin límite.
 *
 * Es global, así que se usa desde cualquier hilo: [send], [receive] y `onSignal` son una de las excepciones a la regla
 * de hilos de `KoreViewModel`. El listener corre donde corre quien escucha: con `onSignal`, en el `viewModelScope`.
 */
public interface AppSignal {
    /** Envía [data] a los oyentes de [key] suscritos ahora. Sin oyentes, la señal se descarta. */
    public fun send(
        key: String,
        data: Any,
    )

    /** Envía una señal sin datos a los oyentes de [key] suscritos ahora. */
    public fun send(key: String)

    /**
     * Escucha [key] hasta que se cancele quien llama. Un error del [listener], también el de un tipo [T] que no
     * corresponde a lo enviado o una `CancellationException` que no viene de cancelar a quien llama (la de un
     * `withTimeout` que vence), va a [UncaughtIntentErrors] y la escucha sigue.
     */
    public suspend fun <T> receive(
        key: String,
        listener: suspend (T) -> Unit,
    )

    /** El bus de la app: se usa como `AppSignal.send(...)`. Lo llaman la app y `onSignal`. */
    public companion object : AppSignal {
        /**
         * Un flow por clave. El mapa es inmutable y se reemplaza entero con `updateAndGet`, que es atómico: se envía
         * y se escucha desde cualquier hilo. Sin `replay`, un flow sin oyentes no retiene ninguna señal.
         */
        private val flows = MutableStateFlow<Map<String, MutableSharedFlow<Any>>>(value = emptyMap())

        override fun send(
            key: String,
            data: Any,
        ) {
            // Sin flow no hay oyentes: no se crea uno solo para descartar la señal.
            flows.value[key]?.tryEmit(value = data)
        }

        override fun send(key: String) {
            send(
                key = key,
                data = Unit,
            )
        }

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T> receive(
            key: String,
            listener: suspend (T) -> Unit,
        ) {
            flow(key = key).collect { data ->
                try {
                    listener(data as T)
                } catch (cancellation: CancellationException) {
                    // Solo se relanza la cancelación de quien escucha. Si sigue activo, la excepción vino de otra
                    // parte (un withTimeout que venció dentro del listener): es un error del listener.
                    if (!currentCoroutineContext().isActive) {
                        throw cancellation
                    }
                    UncaughtIntentErrors.report(error = cancellation)
                } catch (error: Throwable) {
                    UncaughtIntentErrors.report(error = error)
                }
            }
        }

        /**
         * Olvida todas las claves: los oyentes que sigan suscritos dejan de recibir lo que se envíe desde ahora. Es un
         * singleton, así que los tests del módulo lo llaman al terminar para no pasarle su estado al siguiente.
         */
        internal fun reset() {
            flows.value = emptyMap()
        }

        private fun flow(key: String): MutableSharedFlow<Any> {
            flows.value[key]?.let { return it }
            // Búfer sin límite: `send` no suspende, y así un oyente lento no le hace perder señales a nadie.
            val flow = MutableSharedFlow<Any>(extraBufferCapacity = Channel.UNLIMITED)
            val registered = flows.updateAndGet { current ->
                if (key in current) current else current + (key to flow)
            }
            return registered.getValue(key = key)
        }
    }
}

/**
 * Escucha la señal [key] mientras viva el ViewModel: deja de escuchar cuando se limpia. Un error del [listener] va a
 * [UncaughtIntentErrors] y la escucha sigue.
 *
 * La escucha empieza cuando arranca la corrutina en el `viewModelScope`. Llamado desde `main`, con el despacho
 * inmediato de la plataforma, es enseguida: ya escucha cuando `onSignal` vuelve. Desde otro hilo, o con un `main` sin
 * despacho inmediato, una señal enviada antes de que arranque se pierde, como cualquier señal sin oyentes.
 */
public fun <T> ViewModel.onSignal(
    key: String,
    listener: suspend (T) -> Unit,
) {
    viewModelScope.launch {
        AppSignal.receive(
            key = key,
            listener = listener,
        )
    }
}

/** Escucha la señal [key], sin datos, mientras viva el ViewModel. Empieza a escuchar como el otro `onSignal`. */
public fun ViewModel.onSignal(
    key: String,
    listener: suspend () -> Unit,
) {
    onSignal<Unit>(key = key) { listener() }
}
