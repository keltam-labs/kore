package com.gucodero.kore.networking

import io.ktor.client.engine.darwin.DarwinHttpRequestException
import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSURLErrorDomain
import platform.Foundation.NSURLErrorTimedOut

@OptIn(ExperimentalForeignApi::class)
internal actual fun platformConnectivity(failure: Throwable): Boolean? =
    (failure as? DarwinHttpRequestException)?.origin
        ?.takeIf { it.domain == NSURLErrorDomain }
        ?.let { it.code == NSURLErrorTimedOut }

internal actual fun isPlatformFetchFailure(failure: Throwable): Boolean = false
