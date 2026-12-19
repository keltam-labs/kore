package com.keltam.kore.networking

import com.keltam.kore.output.Output
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json

/** El resultado de una llamada de red, con datos en caso de éxito y un [NetworkError] en caso de fallo. */
public typealias NetworkOutput<T> = Output<T, NetworkError>

/** Los fallos que distingue [safeApiCall]. */
public sealed interface NetworkError {
    /** Una respuesta fuera de 2xx, con las cabeceras y el cuerpo disponible como texto. */
    public data class Http(
        val code: Int,
        val body: String,
        val headers: Map<String, List<String>>,
    ) : NetworkError

    /** Un fallo de conexión o de transporte. [isTimeout] indica que vence un plazo de red. */
    public data class Connectivity(
        val cause: Throwable,
        val isTimeout: Boolean,
    ) : NetworkError

    /** Un fallo al convertir el contenido de una petición o respuesta. */
    public data class Serialization(
        val cause: Throwable,
    ) : NetworkError

    /** Una excepción que la llamada no reconoce como fallo de red o conversión. */
    public data class Unexpected(
        val cause: Throwable,
    ) : NetworkError
}

/** Lee el cuerpo JSON del error con [json] y devuelve `null` si la conversión falla. */
public inline fun <reified T> NetworkError.Http.decodeBody(json: Json = Json): T? = try {
    json.decodeFromString<T>(string = body)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    null
}

/** Traduce un fallo o reacciona a él, por ejemplo cerrando la sesión ante un 401. */
public fun interface NetworkErrorMapper {
    /** Recibe el error de la llamada y devuelve el que recibe el consumidor. */
    public suspend fun map(error: NetworkError): NetworkError
}
