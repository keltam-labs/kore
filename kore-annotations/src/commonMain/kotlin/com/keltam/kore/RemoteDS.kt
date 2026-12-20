package com.keltam.kore

/**
 * Remote data source registered in Koin as `factory { }`. Names end in `RemoteDS`. Classes follow [DataSource]
 * rules. For HTTP interfaces, Kore generates a Ktor implementation. [client] selects a named client or the default
 * client when blank. Enable `networking()` for interfaces and omit [client] on classes.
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
