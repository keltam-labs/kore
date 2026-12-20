package com.keltam.kore

/**
 * Local data source registered in Koin as `factory { }`. The class name ends in `LocalDS` and follows [DataSource]
 * rules.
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
