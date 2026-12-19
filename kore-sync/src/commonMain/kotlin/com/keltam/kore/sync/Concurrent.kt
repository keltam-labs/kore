package com.keltam.kore.sync

/**
 * Ejecuta sin cola una función suspendida de un repositorio, o todas las de su implementación.
 *
 * ```kotlin
 * @Concurrent
 * override suspend fun refresh(): Unit = remote.refresh()
 * ```
 */
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Concurrent
