package com.keltam.kore.navigation

import com.keltam.kore.KoreInternalApi
import com.keltam.kore.UncaughtIntentErrors
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow

/** Entrega enlaces al [MainHost] exterior, incluso si llegan antes de que se monte. */
public object KoreDeepLinks {
    internal val queue = KoreDeepLinkQueue(browserInitialUrl)

    /** Encola una URL para abrirla en el host principal. */
    public fun open(url: String): Unit = queue.open(url)
}

internal class KoreDeepLinkQueue(
    private val readInitialUrl: (() -> String)?,
) {
    private val initialHandled = MutableStateFlow(false)
    private val pending = Channel<String>(
        Channel.UNLIMITED,
        onUndeliveredElement = ::requeue,
    )

    private fun requeue(url: String) {
        pending.trySend(url)
    }

    fun open(url: String) {
        initialHandled.value = true
        requeue(url)
    }

    suspend fun deliverInitialTo(router: KoreHostRouter) {
        val readUrl = readInitialUrl ?: return
        if (initialHandled.compareAndSet(false, true)) {
            deliver(router, readUrl())
        }
    }

    suspend fun deliverTo(router: KoreHostRouter) {
        for (url in pending) deliver(router, url)
    }

    @OptIn(KoreInternalApi::class)
    private suspend fun deliver(
        router: KoreHostRouter,
        url: String,
    ) {
        val result = try {
            router.open(
                url,
                waitForHost = true,
            )
        } catch (error: CancellationException) {
            requeue(url)
            throw error
        } catch (error: Throwable) {
            KoreNavigationResult.Failed(error)
        }
        if (result is KoreNavigationResult.Failed) {
            UncaughtIntentErrors.reportNavigationError(result.error)
        }
    }
}
