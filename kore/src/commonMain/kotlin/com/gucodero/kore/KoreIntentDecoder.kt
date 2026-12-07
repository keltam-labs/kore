package com.gucodero.kore

/** Convierte el nombre serial y el objeto JSON de un intent en el valor que atiende el ViewModel. */
public fun interface KoreIntentDecoder<I : UiIntent> {
    /** Decodifica [json] como el intent identificado por [type]. */
    public fun decode(type: String, json: String): I
}

/** Un fallo al preparar el intent de nombre serial [type] para su despacho. */
public class KoreIntentDecodingException(
    public val type: String,
    message: String,
    cause: Throwable? = null,
) : IllegalArgumentException("$message (type: $type)", cause)
