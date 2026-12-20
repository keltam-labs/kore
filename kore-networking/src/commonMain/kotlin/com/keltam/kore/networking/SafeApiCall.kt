package com.keltam.kore.networking

import com.keltam.kore.KoreInternalApi
import com.keltam.kore.output.Output
import io.ktor.client.call.NoTransformationFoundException
import io.ktor.client.network.sockets.ConnectTimeoutException
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestTimeoutException
import io.ktor.client.plugins.ResponseException
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import io.ktor.serialization.JsonConvertException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.io.IOException
import kotlinx.serialization.SerializationException

/**
 * Runs [block] and maps exceptions to a typed result. With `expectSuccess = false`, call [requireSuccess] on the
 * response before decoding it.
 */
public suspend fun <T> safeApiCall(block: suspend () -> T): NetworkOutput<T> = safeApiCall(
    mapper = null,
    block = block,
)

/**
 * Runs [block] and applies [mapper] once on failure. Mapper exceptions propagate. Generated code can pass the
 * optional mapper the app registers in Koin.
 */
public suspend fun <T> safeApiCall(
    mapper: NetworkErrorMapper?,
    block: suspend () -> T,
): NetworkOutput<T> {
    val error = try {
        return Output.Success(data = block())
    } catch (failure: Throwable) {
        currentCoroutineContext().ensureActive()
        if (failure is CancellationException) {
            throw failure
        }
        val causes = failure.checkedCauses()
        when {
            failure is DtoMappingException -> NetworkError.Serialization(cause = failure.failure)
            failure is HttpStatusException -> failure.response.toNetworkError()
            failure is ResponseException -> failure.response.toNetworkError()
            causes.any {
                it is HttpRequestTimeoutException || it is ConnectTimeoutException ||
                    it is SocketTimeoutException || platformConnectivity(failure = it) == true
            } ->
                NetworkError.Connectivity(
                    cause = failure,
                    isTimeout = true,
                )
            causes.any {
                it is SerializationException || it is JsonConvertException || it is NoTransformationFoundException
            } ->
                NetworkError.Serialization(cause = failure)
            causes.any {
                isPlatformFetchFailure(failure = it) || it is IOException || platformConnectivity(failure = it) == false
            } ->
                NetworkError.Connectivity(
                    cause = failure,
                    isTimeout = false,
                )
            failure is Exception -> NetworkError.Unexpected(cause = failure)
            else -> throw failure
        }
    }
    return Output.Failure(error = mapper?.map(error = error) ?: error)
}

/**
 * Returns this response for a 2xx status. Otherwise throws an exception that [safeApiCall] maps to
 * [NetworkError.Http]. Call before reading the success body.
 */
public fun HttpResponse.requireSuccess(): HttpResponse {
    if (!status.isSuccess()) {
        throw HttpStatusException(response = this)
    }
    return this
}

/** Preserves DTO mapper failure classification in generated code. */
@KoreInternalApi
public fun <T> mapNetworkDto(block: () -> T): T = try {
    block()
} catch (failure: CancellationException) {
    throw failure
} catch (failure: Exception) {
    failure.checkedCauses()
    throw DtoMappingException(failure = failure)
}

private class DtoMappingException(
    val failure: Exception,
) : Exception(failure)

private class HttpStatusException(
    val response: HttpResponse,
) : Exception("HTTP status ${response.status.value}")

private suspend fun HttpResponse.toNetworkError(): NetworkError.Http {
    val body = try {
        bodyAsText()
    } catch (failure: Throwable) {
        currentCoroutineContext().ensureActive()
        if (failure is CancellationException) {
            throw failure
        }
        failure.checkedCauses()
        ""
    }
    return NetworkError.Http(
        code = status.value,
        body = body,
        headers = headers.entries().associate {
            it.key to it.value.toList()
        },
    )
}

/** Propagates the original failure if it contains an [Error] unrelated to the fetch wrapper. */
private fun Throwable.checkedCauses(): List<Throwable> = buildList {
    var current: Throwable? = this@checkedCauses
    while (true) {
        val cause = current ?: break
        if (any { it === cause }) {
            break
        }
        if (cause is Error && !isPlatformFetchFailure(failure = cause)) {
            throw this@checkedCauses
        }
        add(element = cause)
        current = cause.cause
    }
}

/** Returns whether a transport failure timed out, or `null` for an unknown type. */
internal expect fun platformConnectivity(failure: Throwable): Boolean?

/** Recognizes the web engine's wrapper for a rejected fetch. */
internal expect fun isPlatformFetchFailure(failure: Throwable): Boolean
