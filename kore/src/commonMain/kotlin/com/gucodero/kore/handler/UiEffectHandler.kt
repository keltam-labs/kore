package com.gucodero.kore.handler

import kotlinx.coroutines.channels.Channel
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

    /**
     * Envía [effect] sin suspender: queda pendiente hasta que [collectUiEffects] lo recibe. Si ya no cabe entre los
     * pendientes, se descarta y el descarte llega a [UncaughtIntentErrors].
     */
    public fun sendUiEffect(effect: E)

    /**
     * Colecta los efectos y atiende cada uno con [handle], de a uno y en el orden en que se enviaron: si llega otro
     * mientras [handle] sigue con el anterior (una navegación que suspende), espera a que termine; no lo cancela. Lo
     * que se reemplaza al llegar algo nuevo (un diálogo, un snackbar) es un [UiSubstate], no un efecto. Suspende
     * mientras colecta: no vuelve hasta que se cancela quien la llamó.
     *
     * Si se cancela quien llama mientras [handle] atiende un efecto, ese efecto no se vuelve a entregar.
     */
    public suspend fun collectUiEffects(handle: suspend (E) -> Unit)
}

/**
 * La implementación por defecto de [UiEffectHandler]: cada efecto se entrega una sola vez. El canal es privado: solo
 * se escribe con [sendUiEffect] y solo se lee con [collectUiEffects], así que nadie de fuera puede cerrarlo.
 *
 * El canal guarda hasta [EFFECT_BUFFER_CAPACITY] efectos pendientes: los que se envían mientras nadie escucha (la
 * pantalla aún no compuso) o mientras el manejador sigue con uno anterior. Al llenarse, el efecto nuevo se descarta
 * y se informa a [UncaughtIntentErrors], para que la pérdida deje rastro. No es ilimitado a propósito: con el
 * ViewModel vivo en la pila y su pantalla sin escuchar, al volver se entregarían navegaciones viejas sin tope.
 */
private class DefaultEffectHandler<E : UiEffect> : UiEffectHandler<E> {

    private val uiEffectChannel = Channel<E>(EFFECT_BUFFER_CAPACITY)

    override fun sendUiEffect(effect: E) {
        // El canal nunca se cierra: trySend solo falla con el búfer lleno.
        if (uiEffectChannel.trySend(effect).isFailure) {
            UncaughtIntentErrors.report(
                IllegalStateException(
                    "Efecto ${effect::class.simpleName} descartado: hay $EFFECT_BUFFER_CAPACITY pendientes sin recibir",
                ),
            )
        }
    }

    override fun E.send() {
        sendUiEffect(this)
    }

    override suspend fun collectUiEffects(handle: suspend (E) -> Unit) {
        uiEffectChannel.receiveAsFlow().collect {
            handle(it)
        }
    }
}

/** Cuántos efectos guarda [DefaultEffectHandler] sin que nadie los reciba antes de descartar los siguientes. */
private const val EFFECT_BUFFER_CAPACITY = 64

/**
 * Crea un [UiEffectHandler]. Guarda hasta 64 efectos sin recibir; con más, descarta los nuevos y lo informa a
 * [UncaughtIntentErrors].
 */
public fun <E : UiEffect> uiEffectHandler(): UiEffectHandler<E> = DefaultEffectHandler()
