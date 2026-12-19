package com.keltam.kore

/**
 * Una fuente de datos local que Kore registra en Koin como `factory { }`.
 *
 * La clase termina en `LocalDS` y sigue las reglas de [DataSource].
 *
 * ```kotlin
 * @LocalDS
 * class ProductLocalDS(private val storage: Storage)
 * // factory { ProductLocalDS(storage = get()) }
 * ```
 */
@DataSource
@Target(AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.BINARY)
public annotation class LocalDS
