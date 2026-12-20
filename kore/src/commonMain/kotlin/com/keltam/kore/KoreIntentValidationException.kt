package com.keltam.kore

/** Violated constraint at [field], a JSON Pointer using serialized keys. */
public data class KoreIntentViolation(
    public val field: String,
    public val rule: String,
    public val message: String,
)

/** Constraints violated by the incoming JSON for the intent with serial name [type]. */
public class KoreIntentValidationException(
    public val type: String,
    public val violations: List<KoreIntentViolation>,
) : IllegalArgumentException(
    "Intent '$type' violates its constraints: " + violations.joinToString { "${it.field}: ${it.message}" },
)
