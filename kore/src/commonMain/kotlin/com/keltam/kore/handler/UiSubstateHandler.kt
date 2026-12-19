package com.keltam.kore.handler

import com.keltam.kore.UiSubstate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlin.reflect.KClass
import kotlin.time.Duration

/**
 * Cómo se habilitan y deshabilitan los substates de UI.
 *
 * Sigue la regla de hilos de `KoreViewModel`: leer y observar ([getUiSubstate], [isUiSubstateEnabled],
 * [observeUiSubstate]) se puede desde cualquier hilo; habilitar, reemplazar, deshabilitar y temporizar, solo desde
 * `main`, el hilo del scope del dueño, donde corren también los temporizadores.
 */
public interface UiSubstateHandler {
    /**
     * Observa el slot del substate [kClass]: emite su valor, o `null` mientras está deshabilitado. Es de solo lectura
     * y siempre tiene valor (el de [getUiSubstate]): se cambia con las demás funciones del handler.
     */
    public fun <E : UiSubstate> observeUiSubstate(kClass: KClass<E>): StateFlow<E?>

    /** El valor actual del substate [kClass], o `null` si está deshabilitado. */
    public fun <E : UiSubstate> getUiSubstate(kClass: KClass<E>): E?

    /** Si el substate [kClass] está habilitado. */
    public fun <E : UiSubstate> isUiSubstateEnabled(kClass: KClass<E>): Boolean

    /**
     * Habilita el substate [kClass] con [value]. Si ya está habilitado, conserva su valor. Cancela el temporizador
     * pendiente del tipo, si lo hay: queda a la vista hasta que se deshabilite.
     */
    public fun <E : UiSubstate> enableUiSubstate(
        kClass: KClass<E>,
        value: E,
    )

    /**
     * Habilita el substate [kClass] o, si ya está habilitado, lo reemplaza por [value] sin pasar por deshabilitado:
     * lo que lo muestra (una hoja, un diálogo) sigue abierto y se dibuja con el valor nuevo. Es para los substates
     * que llevan un estado que cambia mientras están a la vista; [enableUiSubstate] conserva el primer valor. Cancela
     * el temporizador pendiente del tipo, si lo hay.
     */
    public fun <E : UiSubstate> replaceUiSubstate(
        kClass: KClass<E>,
        value: E,
    )

    /** Deshabilita el substate [kClass] y cancela su temporizador pendiente, si lo hay. */
    public fun <E : UiSubstate> disableUiSubstate(kClass: KClass<E>)

    /**
     * Habilita el substate [kClass] con [value] durante [duration] y después lo deshabilita. El temporizador corre
     * en el scope del dueño del handler: si el dueño se destruye, se cancela con él.
     *
     * Si ya está habilitado, a diferencia de [enableUiSubstate], toma [value] y el reloj vuelve a empezar: un snackbar
     * con un mensaje nuevo tiene que mostrar ese mensaje durante su tiempo completo, no dejar el viejo a la vista con
     * el reloj del nuevo. Cada llamada cancela el temporizador anterior del tipo, y también lo cancelan
     * [enableUiSubstate] sin tiempo, [replaceUiSubstate], [disableUiSubstate] y [disableAllUiSubstates]: un
     * temporizador viejo nunca cierra un substate que se abrió después.
     */
    public fun <E : UiSubstate> enableUiSubstate(
        kClass: KClass<E>,
        value: E,
        duration: Duration,
    )

    /** Deshabilita todos los substates y cancela sus temporizadores pendientes. */
    public fun disableAllUiSubstates()
}

/** Observa el slot del substate [E]: emite su valor, o `null` mientras está deshabilitado. */
public inline fun <reified E : UiSubstate> UiSubstateHandler.observeUiSubstate(): StateFlow<E?> =
    observeUiSubstate(kClass = E::class)

/** El valor actual del substate [E], o `null` si está deshabilitado. */
public inline fun <reified E : UiSubstate> UiSubstateHandler.getUiSubstate(): E? = getUiSubstate(kClass = E::class)

/** Si el substate [E] está habilitado. */
public inline fun <reified E : UiSubstate> UiSubstateHandler.isUiSubstateEnabled(): Boolean =
    isUiSubstateEnabled(kClass = E::class)

/** Habilita el substate [E] con [value] (ver [UiSubstateHandler.enableUiSubstate]). */
public inline fun <reified E : UiSubstate> UiSubstateHandler.enableUiSubstate(value: E) {
    enableUiSubstate(
        kClass = E::class,
        value = value,
    )
}

/** Habilita el substate [E] o lo reemplaza por [value] (ver [UiSubstateHandler.replaceUiSubstate]). */
public inline fun <reified E : UiSubstate> UiSubstateHandler.replaceUiSubstate(value: E) {
    replaceUiSubstate(
        kClass = E::class,
        value = value,
    )
}

/** Deshabilita el substate [E]. */
public inline fun <reified E : UiSubstate> UiSubstateHandler.disableUiSubstate() {
    disableUiSubstate(kClass = E::class)
}

/** Habilita el substate [E] con [value] durante [duration]. */
public inline fun <reified E : UiSubstate> UiSubstateHandler.enableUiSubstate(
    value: E,
    duration: Duration,
) {
    enableUiSubstate(
        kClass = E::class,
        value = value,
        duration = duration,
    )
}

/**
 * La implementación por defecto de [UiSubstateHandler].
 *
 * @param coroutineScope el scope del dueño del handler (el `viewModelScope` del ViewModel, el de la composición en
 *   las previews), donde corren los substates temporizados: muere con su dueño.
 */
private class DefaultUiSubstateHandler(
    private val coroutineScope: CoroutineScope,
) : UiSubstateHandler {
    /**
     * El temporizador pendiente de cada tipo de substate; se quita al vencer o al cancelarse. No se sincroniza: solo
     * lo tocan las funciones que se llaman desde `main` y los temporizadores, que corren en [coroutineScope], también
     * en `main`.
     */
    private val timers = mutableMapOf<KClass<*>, Job>()

    /**
     * Un slot por tipo de substate. El mapa es inmutable y se reemplaza entero con `updateAndGet`, que es atómico:
     * leer y registrar un slot ([observeUiSubstate]) se puede desde cualquier hilo, mientras `main` registra otros.
     */
    private val substates = MutableStateFlow<Map<KClass<*>, MutableStateFlow<Any?>>>(value = emptyMap())

    private fun <E : UiSubstate> slot(kClass: KClass<E>): MutableStateFlow<Any?> {
        substates.value[kClass]?.let { return it }
        val slot = MutableStateFlow<Any?>(value = null)
        val registered = substates.updateAndGet { current ->
            if (kClass in current) current else current + (kClass to slot)
        }
        return registered.getValue(key = kClass)
    }

    /** El slot de cada tipo solo guarda valores de ese tipo (o `null`), así que el cast no falla. */
    @Suppress("UNCHECKED_CAST")
    override fun <E : UiSubstate> observeUiSubstate(kClass: KClass<E>): StateFlow<E?> =
        slot(kClass = kClass).asStateFlow() as StateFlow<E?>

    @Suppress("UNCHECKED_CAST")
    override fun <E : UiSubstate> getUiSubstate(kClass: KClass<E>): E? = substates.value[kClass]?.value as E?

    override fun <E : UiSubstate> isUiSubstateEnabled(kClass: KClass<E>): Boolean =
        getUiSubstate(kClass = kClass) != null

    override fun <E : UiSubstate> enableUiSubstate(
        kClass: KClass<E>,
        value: E,
    ) {
        cancelTimer(kClass = kClass)
        if (isUiSubstateEnabled(kClass = kClass)) {
            return
        }
        slot(kClass = kClass).value = value
    }

    override fun <E : UiSubstate> replaceUiSubstate(
        kClass: KClass<E>,
        value: E,
    ) {
        cancelTimer(kClass = kClass)
        slot(kClass = kClass).value = value
    }

    override fun <E : UiSubstate> disableUiSubstate(kClass: KClass<E>) {
        cancelTimer(kClass = kClass)
        if (!isUiSubstateEnabled(kClass = kClass)) {
            return
        }
        slot(kClass = kClass).value = null
    }

    /**
     * El temporizador escribe el slot directamente, sin pasar por las funciones públicas, que lo cancelarían. Arranca
     * después de quedar en [timers] para que, si termina sin suspenderse (un dispatcher inmediato con tiempo cero), su
     * entrada no se quede en el mapa.
     */
    override fun <E : UiSubstate> enableUiSubstate(
        kClass: KClass<E>,
        value: E,
        duration: Duration,
    ) {
        cancelTimer(kClass = kClass)
        val timer = coroutineScope.launch(start = CoroutineStart.LAZY) {
            slot(kClass = kClass).value = value
            delay(duration = duration)
            timers.remove(key = kClass)
            slot(kClass = kClass).value = null
        }
        timers[kClass] = timer
        timer.start()
    }

    override fun disableAllUiSubstates() {
        timers.values.forEach { timer -> timer.cancel() }
        timers.clear()
        substates.value.values.forEach { slot -> slot.value = null }
    }

    private fun cancelTimer(kClass: KClass<*>) {
        timers.remove(key = kClass)?.cancel()
    }
}

/**
 * Crea un [UiSubstateHandler].
 *
 * @param coroutineScope el scope del dueño del handler, donde corren los substates temporizados: al cancelarse, se
 *   cancelan con él.
 */
public fun uiSubstateHandler(coroutineScope: CoroutineScope): UiSubstateHandler =
    DefaultUiSubstateHandler(coroutineScope = coroutineScope)
