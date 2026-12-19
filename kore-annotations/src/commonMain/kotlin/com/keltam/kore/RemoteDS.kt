package com.keltam.kore

/**
 * Una fuente de datos remota que Kore registra en Koin como `factory { }`.
 *
 * El nombre termina en `RemoteDS`. Una clase sigue las reglas de [DataSource].
 * En una interfaz HTTP, Kore genera la implementación con Ktor. [client] elige el
 * cliente por nombre. Si está vacío o contiene solo espacios, se usa el cliente por defecto.
 * Activa `networking()` para interfaces y omite [client] en las clases.
 *
 * ```kotlin
 * @RemoteDS(client = "products")
 * interface ProductsRemoteDS {
 *     @Get("products")
 *     suspend fun products(): NetworkOutput<List<String>>
 * }
 * ```
 *
 * ```kotlin
 * @RemoteDS
 * class ProductRemoteDS(private val api: ProductApi)
 * // factory { ProductRemoteDS(api = get()) }
 * ```
 */
@DataSource
@Target(AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.BINARY)
public annotation class RemoteDS(
    val client: String = "",
)
