package com.gucodero.kore

/**
 * Una fuente de datos remota que Kore registra en Koin como `factory { }`.
 *
 * La clase termina en `RemoteDS` y sigue las reglas de [DataSource].
 *
 * ```kotlin
 * @RemoteDS
 * class ProductRemoteDS(private val api: ProductApi)
 * // factory { ProductRemoteDS(api = get()) }
 * ```
 */
@DataSource
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
public annotation class RemoteDS
