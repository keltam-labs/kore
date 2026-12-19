package com.keltam.kore

/** Describe una clase o propiedad en el Kore spec. */
@Target(AnnotationTarget.CLASS, AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Description(
    val value: String,
)

/** Límite inferior inclusivo de un campo entero. */
@Target(AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Min(
    val value: Long,
)

/** Límite superior inclusivo de un campo entero. */
@Target(AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Max(
    val value: Long,
)

/** Límite inferior inclusivo y finito de un campo decimal. */
@Target(AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.BINARY)
public annotation class DecimalMin(
    val value: Double,
)

/** Límite superior inclusivo y finito de un campo decimal. */
@Target(AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.BINARY)
public annotation class DecimalMax(
    val value: Double,
)

/** Límites inclusivos de longitud de un String, en puntos de código Unicode. */
@Target(AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Length(
    val min: Int = 0,
    val max: Int = Int.MAX_VALUE,
)

/**
 * Busca una coincidencia en el String. Usa el subconjunto común de Kotlin Regex y ECMA-262
 * que comprueba Kore al compilar, sin extensiones de motor como flags, referencias ni lookaround.
 * Requiere `@Length(max = …)` en el mismo campo, por ejemplo, `@Length(max = 100)`.
 * KSP rechaza repeticiones sin cota superior de grupos con cuantificadores internos o alternativas
 * que pueden solaparse. `\s` y `\S` usan la clase de espacios de [Char.isWhitespace].
 * Si falla [Length] o [NotBlank] en el mismo campo, Kore omite la búsqueda.
 */
@Target(AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Pattern(
    val regex: String,
)

/** Límites inclusivos de cantidad de elementos de una lista o set. */
@Target(AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Size(
    val min: Int = 0,
    val max: Int = Int.MAX_VALUE,
)

/**
 * Exige al menos un carácter para el que [Char.isWhitespace] devuelve `false`.
 * El esquema enumera los mismos espacios que usa `\s` en [Pattern].
 */
@Target(AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.BINARY)
public annotation class NotBlank
