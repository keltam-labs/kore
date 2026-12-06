package com.gucodero.kore

import kotlin.reflect.KClass

/**
 * Una instancia nueva por cada petición que Kore registra en Koin como `factory { }`. Se crea al pedirla.
 *
 * Va sobre una clase o una función de primer nivel, pública o `internal`, no genérica.
 * La clase debe ser concreta y tener un constructor primario. Se registra por su clase y por cada supertipo
 * de [binds]. La función declara explícitamente su tipo de retorno, que es el tipo registrado, y no puede
 * ser de extensión ni devolver `Unit` o un tipo que admita null. [binds] solo se usa en clases.
 *
 * Koin pide los parámetros del constructor o de la función con `get()`, con `get(named("…"))` si llevan [Named]
 * y con `getOrNull()` si admiten null. Los parámetros con valor por defecto conservan ese valor.
 * Si se indica [name], Kore registra con `named("…")` y quien pide la dependencia usa [Named].
 *
 * Cada declaración lleva una sola anotación de registro. Esta es la de Kore y no se combina con otras de
 * Kore ni con `@Single`, `@Factory` o `@KoinViewModel` de Koin Annotations.
 * Un tipo con el mismo nombre solo se puede registrar una vez con [Single] o [Factory] en cada módulo Gradle,
 * ya sea por la clase, por [binds] o por el retorno de una función.
 *
 * ```kotlin
 * @Factory(name = "iso")
 * fun isoFormatter(): DateFormatter = …
 * // factory<DateFormatter>(named("iso")) { isoFormatter() }
 * ```
 */
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.BINARY)
public annotation class Factory(
    /** Los supertipos por los que también se registra la clase. */
    val binds: Array<KClass<*>> = [],
    /** El nombre del registro en Koin. Si está vacío, se registra sin nombre. */
    val name: String = "",
)
