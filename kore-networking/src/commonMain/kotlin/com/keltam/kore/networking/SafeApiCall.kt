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
 * Ejecuta [block] y traduce sus excepciones a un resultado tipado. Con `expectSuccess = false`,
 * llama a [requireSuccess] sobre la respuesta antes de decodificarla.
 */
public suspend fun <T> safeApiCall(block: suspend () -> T): NetworkOutput<T> = safeApiCall(
    mapper = null,
    block = block,
)

/**
 * Ejecuta [block] y aplica [mapper] una vez si falla. Las excepciones del mapper se propagan.
 * El código generado puede pasar el mapper opcional que la app registra en Koin.
 */
public suspend fun <T> safeApiCall(
    mapper: NetworkErrorMapper?,
    block: suspend () -> T,
): NetworkOutput<T> {
    val error = try {
        return Output.Success(block())
    } catch (failure: Throwable) {
        currentCoroutineContext().ensureActive()
        if (failure is CancellationException) {
            throw failure
        }
        val causes = failure.checkedCauses()
        when {
            failure is DtoMappingException -> NetworkError.Serialization(failure.failure)
            failure is HttpStatusException -> failure.response.toNetworkError()
            failure is ResponseException -> failure.response.toNetworkError()
            causes.any {
                it is HttpRequestTimeoutException || it is ConnectTimeoutException ||
                    it is SocketTimeoutException || platformConnectivity(it) == true
            } ->
                NetworkError.Connectivity(
                    failure,
                    isTimeout = true,
                )
            causes.any {
                it is SerializationException || it is JsonConvertException ||
                    it is NoTransformationFoundException
            } ->
                NetworkError.Serialization(failure)
            causes.any { isPlatformFetchFailure(it) || it is IOException || platformConnectivity(it) == false } ->
                NetworkError.Connectivity(
                    failure,
                    isTimeout = false,
                )
            failure is Exception -> NetworkError.Unexpected(failure)
            else -> throw failure
        }
    }
    return Output.Failure(mapper?.map(error) ?: error)
}

/**
 * Devuelve esta respuesta si su estado es 2xx. Para cualquier otro estado lanza una excepción
 * que [safeApiCall] traduce a [NetworkError.Http]. Úsala antes de leer el cuerpo de éxito.
 */
public fun HttpResponse.requireSuccess(): HttpResponse {
    if (!status.isSuccess()) {
        throw HttpStatusException(this)
    }
    return this
}

/** Conserva la clasificación de los fallos de un mapper de DTO en el código generado. */
@KoreInternalApi
public fun <T> mapNetworkDto(block: () -> T): T = try {
    block()
} catch (failure: CancellationException) {
    throw failure
} catch (failure: Exception) {
    failure.checkedCauses()
    throw DtoMappingException(failure)
}

private class DtoMappingException(
    val failure: Exception,
) : Exception(failure)

private class HttpStatusException(
    val response: HttpResponse,
) : Exception("Estado HTTP ${response.status.value}")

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
    return NetworkError.Http(status.value, body, headers.entries().associate { it.key to it.value.toList() })
}

/** Propaga el fallo original si contiene un [Error] ajeno al envoltorio de fetch. */
private fun Throwable.checkedCauses(): List<Throwable> = buildList {
    var current: Throwable? = this@checkedCauses
    while (true) {
        val cause = current ?: break
        if (any { it === cause }) {
            break
        }
        if (cause is Error && !isPlatformFetchFailure(cause)) {
            throw this@checkedCauses
        }
        add(cause)
        current = cause.cause
    }
}

/** Devuelve si el fallo de transporte vence por plazo, o `null` si el tipo no se reconoce. */
internal expect fun platformConnectivity(failure: Throwable): Boolean?

/** Reconoce el envoltorio que usa el motor web para un rechazo de fetch. */
internal expect fun isPlatformFetchFailure(failure: Throwable): Boolean
