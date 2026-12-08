package com.gucodero.kore.navigation

import com.gucodero.kore.KoreInternalApi
import com.gucodero.kore.UncaughtIntentErrors
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow

/** Entrega enlaces al [MainHost] exterior, incluso si llegan antes de que se monte. */
public object KoreDeepLinks {
    internal val queue = KoreDeepLinkQueue(browserInitialUrl)

    /** Encola una URL para abrirla en el host principal. */
    public fun open(url: String): Unit = queue.open(url)
}

internal class KoreDeepLinkQueue(private val readInitialUrl: (() -> String)?) {
    private val initialHandled = MutableStateFlow(false)
    private val pending = Channel<String>(Channel.UNLIMITED)

    fun open(url: String) {
        initialHandled.value = true
        pending.trySend(url)
    }

    fun enqueueInitial() {
        val readUrl = readInitialUrl ?: return
        if (initialHandled.compareAndSet(false, true)) pending.trySend(readUrl())
    }

    @OptIn(KoreInternalApi::class)
    suspend fun deliverTo(navigation: KoreNavigation) {
        for (url in pending) {
            val result = navigation.open(url)
            if (result is KoreNavigationResult.Failed) UncaughtIntentErrors.reportNavigationError(result.error)
        }
    }
}
