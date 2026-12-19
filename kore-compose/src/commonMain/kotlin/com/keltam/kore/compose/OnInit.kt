package com.keltam.kore.compose

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import com.keltam.kore.handler.UiStateHandler
import kotlinx.coroutines.CoroutineScope

/**
 * Corre [block] una sola vez por ViewModel: la primera vez que la pantalla entra en la composición. Al volver a la
 * pantalla (otra composición con el mismo ViewModel) no vuelve a correr. Lo habitual es enviar el intent que carga
 * la pantalla: `OnInit { execUiIntent(SessionUiIntent.Initialization) }`.
 *
 * El ViewModel queda inicializado cuando [block] termina; si la pantalla sale de la composición antes, vuelve a
 * correr la próxima vez. Como la marca vive en memoria, igual que el estado, si el sistema recrea el proceso la
 * inicialización vuelve a correr con el ViewModel nuevo. Dentro de un [ScreenPreview] no corre.
 */
@Composable
public fun <H : UiStateHandler<*>> StatefulScope<H>.OnInit(block: suspend CoroutineScope.() -> Unit) {
    if (isPreview()) {
        return
    }
    val stateHandler = handler as UiStateHandler<*>
    val latestBlock by rememberUpdatedState(newValue = block)
    LaunchedEffect(key1 = stateHandler) {
        if (!stateHandler.isInitialized) {
            latestBlock()
            stateHandler.markInitialized()
        }
    }
}
