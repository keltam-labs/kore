package com.keltam.kore

/** Converts an intent's serial name and JSON object to the value handled by the view model. */
@KoreInternalApi
public fun interface KoreIntentDecoder<I : UiIntent> {
    /**
     * Decodes [json] as the intent identified by [type]. The generated decoder checks field constraints on supplied
     * fields and throws [KoreIntentValidationException] on failure. Omitted fields use trusted code defaults and
     * skip validation.
     */
    public fun decode(
        type: String,
        json: String,
    ): I
}

/** Failure preparing an intent with serial name [type] for dispatch. */
public class KoreIntentDecodingException(
    public val type: String,
    message: String,
    cause: Throwable? = null,
) : IllegalArgumentException(
    "$message (type: $type)",
    cause,
)
