package com.keltam.kore.networking

internal actual fun platformConnectivity(failure: Throwable): Boolean? = null

internal actual fun isPlatformFetchFailure(failure: Throwable): Boolean =
    // Ktor wraps the JavaScript rejection in an Error with the rejection as its cause.
    failure::class == Error::class && failure.cause != null
