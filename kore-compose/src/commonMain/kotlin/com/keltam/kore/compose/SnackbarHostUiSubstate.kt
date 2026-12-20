package com.keltam.kore.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import com.keltam.kore.UiSubstate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.reflect.KClass
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** Snackbar content receiver ([SnackbarHostUiSubstateScope.SnackbarUiSubstate]). */
public interface UiSubstateSnackbarScope {
    /** Dismisses the snackbar early so the next queued snackbar appears immediately. */
    public fun dismiss()
}

/**
 * Renders the current snackbar in place, typically in the `snackbarHost` of a `Scaffold`. In [content], declare a
 * [SnackbarHostUiSubstateScope.SnackbarUiSubstate] with your own composable for each snackbar substate.
 *
 * Queued snackbars appear one at a time for [defaultDuration] unless overridden. Enqueueing immediately disables the
 * substate so the view model can enable it again to queue another snackbar.
 */
@Composable
public fun StatefulScope<*>.SnackbarHostUiSubstate(
    defaultDuration: Duration = 3.seconds,
    content: @Composable SnackbarHostUiSubstateScope.() -> Unit,
) {
    val queue = remember {
        Channel<QueuedSnackbar>(capacity = Channel.UNLIMITED)
    }
    var active by remember { mutableStateOf<ActiveSnackbar?>(value = null) }
    val hostScope = remember(
        key1 = this,
        key2 = queue,
    ) {
        SnackbarHostUiSubstateScope(
            statefulScope = this,
            queue = queue,
        )
    }
    val latestDefaultDuration by rememberUpdatedState(newValue = defaultDuration)
    LaunchedEffect(key1 = queue) {
        for (snackbar in queue) {
            val dismissed = CompletableDeferred<Unit>()
            val current = ActiveSnackbar(
                dismissed = dismissed,
                content = snackbar.content,
            )
            active = current
            withTimeoutOrNull(timeout = snackbar.duration ?: latestDefaultDuration) { dismissed.await() }
            if (active === current) {
                active = null
            }
        }
    }
    hostScope.content()
    active?.let { snackbar ->
        val snackbarScope = remember(key1 = snackbar) {
            object : UiSubstateSnackbarScope {
                override fun dismiss() {
                    snackbar.dismissed.complete(value = Unit)
                }
            }
        }
        snackbar.content(snackbarScope)
    }
}

/** Receiver for [SnackbarHostUiSubstate] where each snackbar substate is declared. */
public class SnackbarHostUiSubstateScope internal constructor(
    private val statefulScope: StatefulScope<*>,
    private val queue: Channel<QueuedSnackbar>,
) {
    /**
     * Queues each enabled value of substate [kClass] with [content], then disables it. The snackbar stays visible
     * for [duration] or the host default.
     */
    @Composable
    public fun <E : UiSubstate> SnackbarUiSubstate(
        kClass: KClass<E>,
        duration: Duration? = null,
        content: @Composable UiSubstateSnackbarScope.(E) -> Unit,
    ) {
        val latestDuration by rememberUpdatedState(newValue = duration)
        val latestContent by rememberUpdatedState(newValue = content)
        val substates = statefulScope.substateHandler
        LaunchedEffect(
            key1 = substates,
            key2 = kClass,
        ) {
            substates.observeUiSubstate(kClass = kClass).collect { value ->
                if (value != null) {
                    queue.send(element = QueuedSnackbar(duration = latestDuration) { latestContent(value) })
                    substates.disableUiSubstate(kClass = kClass)
                }
            }
        }
    }

    /** Shows each value of substate [E] as a snackbar. See the `KClass` overload. */
    @Composable
    public inline fun <reified E : UiSubstate> SnackbarUiSubstate(
        duration: Duration? = null,
        noinline content: @Composable UiSubstateSnackbarScope.(E) -> Unit,
    ) {
        SnackbarUiSubstate(
            kClass = E::class,
            duration = duration,
            content = content,
        )
    }
}

/** Queued snackbar content and duration (`null` uses the host default). */
internal class QueuedSnackbar(
    internal val duration: Duration?,
    internal val content: @Composable UiSubstateSnackbarScope.() -> Unit,
)

private class ActiveSnackbar(
    val dismissed: CompletableDeferred<Unit>,
    val content: @Composable UiSubstateSnackbarScope.() -> Unit,
)
