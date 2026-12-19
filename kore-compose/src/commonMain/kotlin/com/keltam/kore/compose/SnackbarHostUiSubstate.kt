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

/** El receptor del contenido de un snackbar ([SnackbarHostUiSubstateScope.SnackbarUiSubstate]). */
public interface UiSubstateSnackbarScope {
    /** Quita el snackbar antes de que venza su tiempo; el siguiente de la cola aparece enseguida. */
    public fun dismiss()
}

/**
 * Un host de snackbars pilotados por substates: dibuja, donde se declara (el `snackbarHost` de un `Scaffold`), el
 * snackbar que toca. Dentro, [content] declara un [SnackbarHostUiSubstateScope.SnackbarUiSubstate] por cada substate
 * que se muestra como snackbar, con su composable: Kore no trae uno propio.
 *
 * Los snackbars se encolan y se muestran de a uno, cada uno durante [defaultDuration] salvo que su declaración diga
 * otro. Cada substate se deshabilita en cuanto entra en la cola, así que el ViewModel puede volver a habilitarlo
 * enseguida para encolar otro.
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

/** El receptor de [SnackbarHostUiSubstate], donde se declara cada substate que se muestra como snackbar. */
public class SnackbarHostUiSubstateScope internal constructor(
    private val statefulScope: StatefulScope<*>,
    private val queue: Channel<QueuedSnackbar>,
) {
    /**
     * Muestra como snackbar cada valor del substate [kClass]: al habilitarse, lo encola con [content] y lo
     * deshabilita. [duration] es su tiempo en pantalla; sin valor, el del host.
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

    /** Muestra como snackbar cada valor del substate [E]; ver la versión con `KClass`. */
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

/** Un snackbar en la cola: su tiempo (o `null`, el del host) y su contenido. */
internal class QueuedSnackbar(
    internal val duration: Duration?,
    internal val content: @Composable UiSubstateSnackbarScope.() -> Unit,
)

private class ActiveSnackbar(
    val dismissed: CompletableDeferred<Unit>,
    val content: @Composable UiSubstateSnackbarScope.() -> Unit,
)
