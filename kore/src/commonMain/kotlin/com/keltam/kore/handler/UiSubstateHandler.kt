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
 * Manages UI substates under the `KoreViewModel` threading rule. Any thread may call [getUiSubstate],
 * [isUiSubstateEnabled] and [observeUiSubstate]. Enable, replace, disable and schedule only on `main`, where the
 * owner's scope runs timers.
 */
public interface UiSubstateHandler {
    /**
     * Read-only flow of the [kClass] slot, always holding [getUiSubstate] or `null` while disabled. Use other
     * handler methods to update it.
     */
    public fun <E : UiSubstate> observeUiSubstate(kClass: KClass<E>): StateFlow<E?>

    /** Current value of substate [kClass], or `null` when disabled. */
    public fun <E : UiSubstate> getUiSubstate(kClass: KClass<E>): E?

    /** Whether substate [kClass] is enabled. */
    public fun <E : UiSubstate> isUiSubstateEnabled(kClass: KClass<E>): Boolean

    /**
     * Enables substate [kClass] with [value], preserving an already enabled value. Cancels any timer for this type
     * so the substate stays visible until disabled.
     */
    public fun <E : UiSubstate> enableUiSubstate(
        kClass: KClass<E>,
        value: E,
    )

    /**
     * Enables substate [kClass] or replaces its value with [value] without disabling it. An open sheet or dialog
     * updates in place. Use this for changing content since [enableUiSubstate] preserves the first value. Cancels
     * any timer for this type.
     */
    public fun <E : UiSubstate> replaceUiSubstate(
        kClass: KClass<E>,
        value: E,
    )

    /** Disables substate [kClass] and cancels any pending timer. */
    public fun <E : UiSubstate> disableUiSubstate(kClass: KClass<E>)

    /**
     * Enables substate [kClass] with [value] for [duration], then disables it. The timer runs in the owner's scope
     * and ends with the owner. A new call replaces an existing value and restarts the timer so a new snackbar
     * message gets its full duration.
     *
     * Each call cancels the previous timer for that type. Untimed [enableUiSubstate], [replaceUiSubstate],
     * [disableUiSubstate] and [disableAllUiSubstates] also cancel it so stale timers cannot close newly opened
     * substates.
     */
    public fun <E : UiSubstate> enableUiSubstate(
        kClass: KClass<E>,
        value: E,
        duration: Duration,
    )

    /** Disables all substates and cancels their timers. */
    public fun disableAllUiSubstates()
}

/** Observes substate [E], emitting its value or `null` when disabled. */
public inline fun <reified E : UiSubstate> UiSubstateHandler.observeUiSubstate(): StateFlow<E?> =
    observeUiSubstate(kClass = E::class)

/** Current value of substate [E], or `null` when disabled. */
public inline fun <reified E : UiSubstate> UiSubstateHandler.getUiSubstate(): E? = getUiSubstate(kClass = E::class)

/** Whether substate [E] is enabled. */
public inline fun <reified E : UiSubstate> UiSubstateHandler.isUiSubstateEnabled(): Boolean =
    isUiSubstateEnabled(kClass = E::class)

/** Enables substate [E] with [value] (see [UiSubstateHandler.enableUiSubstate]). */
public inline fun <reified E : UiSubstate> UiSubstateHandler.enableUiSubstate(value: E) {
    enableUiSubstate(
        kClass = E::class,
        value = value,
    )
}

/** Enables substate [E] or replaces it with [value] (see [UiSubstateHandler.replaceUiSubstate]). */
public inline fun <reified E : UiSubstate> UiSubstateHandler.replaceUiSubstate(value: E) {
    replaceUiSubstate(
        kClass = E::class,
        value = value,
    )
}

/** Disables substate [E]. */
public inline fun <reified E : UiSubstate> UiSubstateHandler.disableUiSubstate() {
    disableUiSubstate(kClass = E::class)
}

/** Enables substate [E] with [value] for [duration]. */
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
 * Default [UiSubstateHandler] implementation.
 *
 * @param coroutineScope Owner's scope for timed substates, either `viewModelScope` or the preview composition scope.
 * Canceled with the owner.
 */
private class DefaultUiSubstateHandler(
    private val coroutineScope: CoroutineScope,
) : UiSubstateHandler {
    /**
     * Pending timer per substate type, removed on expiry or cancellation. Only functions on `main` and timers
     * running in [coroutineScope] on `main` access it, so no synchronization is needed.
     */
    private val timers = mutableMapOf<KClass<*>, Job>()

    /**
     * One slot per substate type. Atomic `updateAndGet` replaces the immutable map so any thread can read and
     * register slots ([observeUiSubstate]) while `main` registers others.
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

    /** Each slot holds only its own type or `null`, so the cast is safe. */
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
     * Write the slot directly because public methods would cancel the timer. Start after registration in [timers] so
     * immediate completion without suspension (zero delay on an immediate dispatcher) leaves no stale entry.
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
 * Creates a [UiSubstateHandler].
 *
 * @param coroutineScope Owner's scope for timed substates. Canceling the scope cancels their timers.
 */
public fun uiSubstateHandler(coroutineScope: CoroutineScope): UiSubstateHandler =
    DefaultUiSubstateHandler(coroutineScope = coroutineScope)
