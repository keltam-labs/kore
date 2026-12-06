package com.gucodero.kore.handler

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.Channel.Factory.BUFFERED
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * Interfaz marcadora para los efectos de UI: lo que el ViewModel le avisa a la UI una sola vez (navegar, devolver
 * un resultado, mover el foco). Lo que se queda a la vista y se cierra (un diálogo, un snackbar) es un
 * [UiSubstate].
 */
public interface UiEffect

/**
 * Cómo se envían y se reciben los efectos de UI.
 *
 * @param E los efectos.
 */
public interface UiEffectHandler<E : UiEffect> {

    /** Envía este efecto. */
    public fun E.send()

    /** Envía [effect]. */
    public fun sendUiEffect(effect: E)

    /**
     * Colecta los efectos y atiende cada uno con [handle]; uno nuevo cancela al anterior que siga en curso. Suspende
     * mientras colecta: no vuelve hasta que se cancela quien la llamó.
     */
    public suspend fun collectUiEffects(handle: suspend (E) -> Unit)
}

/**
 * La implementación por defecto de [UiEffectHandler]: cada efecto se entrega una sola vez. El canal es privado: solo
 * se escribe con [sendUiEffect] y solo se lee con [collectUiEffects], así que nadie de fuera puede cerrarlo.
 */
private class DefaultEffectHandler<E : UiEffect> : UiEffectHandler<E> {

    private val uiEffectChannel = Channel<E>(BUFFERED)

    override fun sendUiEffect(effect: E) {
        uiEffectChannel.trySend(effect)
    }

    override fun E.send() {
        sendUiEffect(this)
    }

    override suspend fun collectUiEffects(handle: suspend (E) -> Unit) {
        uiEffectChannel.receiveAsFlow().collectLatest {
            handle(it)
        }
    }
}

/** Crea un [UiEffectHandler]. */
public fun <E : UiEffect> uiEffectHandler(): UiEffectHandler<E> = DefaultEffectHandler()
