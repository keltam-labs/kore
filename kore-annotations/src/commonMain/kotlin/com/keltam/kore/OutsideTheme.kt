package com.keltam.kore

/**
 * Identifica código visual ajeno al tema, como un mapa, un código de barras o un color elegido por el usuario.
 * Usa el alcance más pequeño que cubra la excepción y explica en [reason] por qué la pieza tiene sus propios valores.
 */
@Target(AnnotationTarget.FILE, AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class OutsideTheme(
    public val reason: String,
)
