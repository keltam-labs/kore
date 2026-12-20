package com.keltam.kore

/**
 * Repository registered in Koin as `factory<Interface>`. Suspending interface functions wait in a queue unless they
 * return Flow or a subtype. The concrete, non-generic, non-inner `<Base>RepositoryImpl` directly implements a single
 * `<Base>Repository` interface, possibly from another Gradle module. The class and its primary constructor must be
 * public or `internal`.
 *
 * ```kotlin
 * @Repository
 * class ProductRepositoryImpl(private val remote: ProductRemoteDS) : ProductRepository {
 *     override suspend fun product(id: String): Product = remote.product(id)
 * }
 * // factory<ProductRepository> { ProductRepositoryQueued(ProductRepositoryImpl(remote = get()), get()) }
 * ```
 */
@Target(AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Repository
