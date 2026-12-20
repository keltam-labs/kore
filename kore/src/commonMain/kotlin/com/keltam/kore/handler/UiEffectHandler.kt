package com.keltam.kore.handler

import com.keltam.kore.UiEffect
import com.keltam.kore.UncaughtIntentErrors
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow

/**
 * Sends and collects one-off UI effects.
 *
 * @param E Effect type.
 */
public interface UiEffectHandler<E : UiEffect> {
    /** Sends this effect. */
    public fun E.send()

    /**
     * Sends [effect] without suspending. It waits for [collectUiEffects] unless the buffer is full, in which case
     * the effect is dropped and reported to [UncaughtIntentErrors].
     */
    public fun sendUiEffect(effect: E)

    /**
     * Collects effects in send order, calling [handle] sequentially. A new effect waits for a suspending handler to
     * finish without canceling it. Use [UiSubstate] for replaceable content such as dialogs and snackbars.
     *
     * Suspends until caller cancellation. Cancellation during [handle] prevents redelivery of the current effect.
     */
    public suspend fun collectUiEffects(handle: suspend (E) -> Unit)
}

/**
 * Default [UiEffectHandler] delivering each effect once. Only [sendUiEffect] and [collectUiEffects] access the
 * private channel, so external callers cannot close it.
 *
 * Buffers up to [EFFECT_BUFFER_CAPACITY] effects before the screen starts listening or while handling an earlier
 * effect. Drops new effects on overflow and reports the loss to [UncaughtIntentErrors]. This bounds stale navigation
 * commands while a view model remains on the back stack without an active screen.
 */
private class DefaultEffectHandler<E : UiEffect> : UiEffectHandler<E> {
    private val uiEffectChannel = Channel<E>(capacity = EFFECT_BUFFER_CAPACITY)

    override fun sendUiEffect(effect: E) {
        // The channel never closes, so trySend fails only when full.
        if (uiEffectChannel.trySend(element = effect).isFailure) {
            UncaughtIntentErrors.report(
                error = IllegalStateException(
                    "Dropped effect ${effect::class.simpleName}: " +
                        "$EFFECT_BUFFER_CAPACITY effects are already pending",
                ),
            )
        }
    }

    override fun E.send() {
        sendUiEffect(effect = this)
    }

    override suspend fun collectUiEffects(handle: suspend (E) -> Unit) {
        uiEffectChannel.receiveAsFlow().collect {
            handle(it)
        }
    }
}

/** Maximum pending effects in [DefaultEffectHandler] before it drops new arrivals. */
private const val EFFECT_BUFFER_CAPACITY = 64

/**
 * Creates a [UiEffectHandler] buffering up to 64 pending effects. Drops additional effects and reports them to
 * [UncaughtIntentErrors].
 */
public fun <E : UiEffect> uiEffectHandler(): UiEffectHandler<E> = DefaultEffectHandler()
