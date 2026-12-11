package com.gucodero.kore.networking

internal actual fun platformConnectivity(failure: Throwable): Boolean? = null

internal actual fun isPlatformFetchFailure(failure: Throwable): Boolean =
    // Ktor envuelve el rechazo de JavaScript en un Error con el rechazo como causa.
    failure::class == Error::class && failure.cause != null
