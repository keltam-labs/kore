package com.gucodero.kore

/** Una restricción incumplida en [field], una ruta JSON Pointer con las claves seriales. */
public data class KoreIntentViolation(
    public val field: String,
    public val rule: String,
    public val message: String,
)

/** Las restricciones que incumple un intent externo decodificado con el nombre serial [type]. */
public class KoreIntentValidationException(
    public val type: String,
    public val violations: List<KoreIntentViolation>,
) : IllegalArgumentException("El intent «$type» incumple sus restricciones: " +
    violations.joinToString { "${it.field}: ${it.message}" })
