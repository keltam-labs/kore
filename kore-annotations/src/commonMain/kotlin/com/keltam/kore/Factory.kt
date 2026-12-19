package com.keltam.kore

import kotlin.reflect.KClass

/**
 * Una instancia nueva por cada petición que Kore registra en Koin como `factory { }`. Se crea al pedirla.
 *
 * La clase es concreta, pública o `internal`, no genérica ni `inner`, con un constructor primario público o
 * `internal`. Se registra por su clase y por cada supertipo de [binds].
 * La función es de primer nivel, pública o `internal`, sin sobrecargas en su paquete, y no puede ser de extensión,
 * genérica ni `suspend`. No admite parámetros de contexto. Se registra por su tipo de retorno resuelto, que puede ser
 * inferido y debe ser no nulo y distinto de `Unit` y `Nothing`. [binds] solo se usa en clases.
 *
 * Koin pide los parámetros con `get()` o `getOrNull()` si admiten null. Con [Named] pasa el qualifier al mismo getter.
 * Los parámetros con valor por defecto conservan ese valor. Si [name] no está en blanco,
 * Kore registra con `named("…")` y quien pide la dependencia usa [Named].
 *
 * Cada declaración lleva una sola anotación de registro. Esta es la de Kore y no se combina con otras de
 * Kore ni con `@Single`, `@Factory` o `@KoinViewModel` de Koin Annotations.
 * Kore comprueba los duplicados por clase y qualifier dentro de cada módulo Gradle, incluidos los supertipos
 * de [binds] y los tipos de retorno de las funciones.
 *
 * ```kotlin
 * @Factory(name = "iso")
 * fun isoFormatter(): DateFormatter = …
 * // factory<DateFormatter>(named("iso")) { isoFormatter() }
 * ```
 */
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Factory(
    /** Los supertipos por los que también se registra la clase. */
    val binds: Array<KClass<*>> = [],
    /**
     * El nombre del registro en Koin. La cadena vacía indica un registro sin nombre.
     * Kore rechaza los nombres formados solo por espacios.
     */
    val name: String = "",
)
