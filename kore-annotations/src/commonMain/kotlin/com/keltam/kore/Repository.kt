package com.keltam.kore

/**
 * Un repositorio que Kore registra en Koin como `factory<Interfaz>`.
 * Las funciones suspendidas de la interfaz esperan turno en una cola, salvo las que devuelven Flow o un subtipo.
 *
 * Se llama `<Base>RepositoryImpl` e implementa directamente una única interfaz llamada `<Base>Repository`,
 * que puede vivir en otro módulo Gradle.
 * La implementación es una clase concreta, pública o `internal`, no genérica ni `inner`, con un
 * constructor primario público o `internal`.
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
