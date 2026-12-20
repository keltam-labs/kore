package com.keltam.kore.networking

import com.keltam.kore.output.Output
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

/** Network call result containing data on success or a [NetworkError] on failure. */
public typealias NetworkOutput<T> = Output<T, NetworkError>

/** Failures distinguished by [safeApiCall]. */
public sealed interface NetworkError {
    /** Non-2xx response with headers and the available body as text. */
    public data class Http(
        val code: Int,
        val body: String,
        val headers: Map<String, List<String>>,
    ) : NetworkError

    /** Connection or transport failure. [isTimeout] indicates a network timeout. */
    public data class Connectivity(
        val cause: Throwable,
        val isTimeout: Boolean,
    ) : NetworkError

    /** Failure converting request or response content. */
    public data class Serialization(
        val cause: Throwable,
    ) : NetworkError

    /** Exception unrecognized as a network or conversion failure. */
    public data class Unexpected(
        val cause: Throwable,
    ) : NetworkError
}

/** Reads the JSON error body with [json], returning `null` on conversion failure. */
public inline fun <reified T> NetworkError.Http.decodeBody(json: Json = Json): T? = try {
    json.decodeFromString<T>(string = body)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

/** Maps or handles a failure, for example by signing out on a 401 response. */
public fun interface NetworkErrorMapper {
    /** Maps the call error to the error delivered to the consumer. */
    public suspend fun map(error: NetworkError): NetworkError
}
