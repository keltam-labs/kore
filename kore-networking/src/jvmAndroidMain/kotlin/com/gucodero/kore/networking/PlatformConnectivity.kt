package com.gucodero.kore.networking

import java.io.IOException
import java.net.SocketTimeoutException

internal actual fun platformConnectivity(failure: Throwable): Boolean? = when (failure) {
    is SocketTimeoutException -> true
    is IOException -> false
    else -> null
}

internal actual fun isPlatformFetchFailure(failure: Throwable): Boolean = false
