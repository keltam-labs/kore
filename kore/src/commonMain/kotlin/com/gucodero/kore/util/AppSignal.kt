package com.gucodero.kore.util

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gucodero.kore.handler.UncaughtIntentErrors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.launch

/**
 * Un bus de señales global, por clave: para avisar algo entre pantallas que no se conocen (la sesión venció, se
 * guardó un registro que otra lista muestra). Es para casos especiales: lo normal es que la UI y el ViewModel se
 * hablen por intents, efectos y substates.
 *
 * Cada clave tiene su canal sin límite, así que una señal enviada antes de que alguien escuche no se pierde.
 */
public interface AppSignal {

    public fun send(key: String, data: Any)

    public fun send(key: String)

    public suspend fun <T> receive(key: String, listener: suspend (T) -> Unit)

    public companion object : AppSignal {

        private val channelMap = mutableMapOf<String, Channel<Any>>()

        override fun send(key: String, data: Any) {
            getChannel(key).trySend(data)
        }

        override fun send(key: String) {
            send(key, Unit)
        }

        @Suppress("UNCHECKED_CAST")
        override suspend fun <T> receive(key: String, listener: suspend (T) -> Unit) {
            getChannel(key).receiveAsFlow().collectLatest {
                listener(it as T)
            }
        }

        private fun getChannel(key: String): Channel<Any> = channelMap.getOrPut(key) { Channel(Channel.UNLIMITED) }
    }
}

/** Escucha la señal [key] mientras viva el ViewModel. Un error del [listener] va a [UncaughtIntentErrors]. */
public fun <T> ViewModel.onSignal(key: String, listener: suspend (T) -> Unit) {
    viewModelScope.launch {
        try {
            AppSignal.receive(key, listener)
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Throwable) {
            UncaughtIntentErrors.report(error)
        }
    }
}

/** Escucha la señal [key], sin datos, mientras viva el ViewModel. */
public fun ViewModel.onSignal(key: String, listener: suspend () -> Unit) {
    onSignal<Unit>(key = key) { listener() }
}
