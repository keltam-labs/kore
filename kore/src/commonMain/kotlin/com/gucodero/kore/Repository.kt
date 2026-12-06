package com.gucodero.kore

/**
 * Un repositorio que Kore registra en Koin como `factory<Interfaz> { Implementación(…) }`, solo por su interfaz.
 *
 * Se llama `<Base>RepositoryImpl` e implementa `<Base>Repository`. La interfaz puede vivir en otro módulo Gradle.
 * La implementación es una clase concreta, pública o `internal`, no genérica, con un constructor primario.
 *
 * ```kotlin
 * @Repository
 * class ProductRepositoryImpl(private val remote: ProductRemoteDS) : ProductRepository {
 *     override suspend fun product(id: String): Product = remote.product(id)
 * }
 * // factory<ProductRepository> { ProductRepositoryImpl(remote = get()) }
 * ```
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
public annotation class Repository
