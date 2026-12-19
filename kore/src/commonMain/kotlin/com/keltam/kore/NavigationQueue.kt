package com.keltam.kore

import com.keltam.kore.navigation.NavCommand
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.isActive

/** Separa las órdenes de los avisos para poder reponer un aviso si se cancela el colector. */
internal class NavigationQueue {
    private val navigationQueue = Channel<NavCommand>(capacity = Channel.UNLIMITED)
    private val navigationReady = Channel<Unit>(
        capacity = Channel.UNLIMITED,
        onUndeliveredElement = { signalNavigation() },
    )

    private fun signalNavigation() {
        navigationReady.trySend(element = Unit).getOrThrow()
    }

    val commands: Flow<NavCommand> = navigationReady.receiveAsFlow().map {
        val context = currentCoroutineContext()
        if (!context.isActive) {
            signalNavigation()
            context.ensureActive()
        }
        navigationQueue.tryReceive().getOrThrow()
    }

    fun enqueue(command: NavCommand) {
        navigationQueue.trySend(element = command).getOrThrow()
        signalNavigation()
    }
}
