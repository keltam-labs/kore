package com.keltam.kore

/** Convierte el nombre serial y el objeto JSON de un intent en el valor que atiende el ViewModel. */
@KoreInternalApi
public fun interface KoreIntentDecoder<I : UiIntent> {
    /**
     * Decodifica [json] como el intent identificado por [type].
     * El decodificador generado comprueba las restricciones de los campos presentes en [json] y lanza
     * [KoreIntentValidationException] si alguna falla. Los campos omitidos toman los valores por defecto
     * del código, que se consideran confiables y quedan fuera de la validación.
     */
    public fun decode(
        type: String,
        json: String,
    ): I
}

/** Un fallo al preparar el intent de nombre serial [type] para su despacho. */
public class KoreIntentDecodingException(
    public val type: String,
    message: String,
    cause: Throwable? = null,
) : IllegalArgumentException(
    "$message (type: $type)",
    cause,
)
