package com.keltam.kore.sync

import kotlin.reflect.KClass

/**
 * Comparte la cola con las funciones que usan la misma clase [marker], incluso en otros repositorios.
 * Los parámetros con [QueueKey] añaden sus valores a la clave compartida.
 *
 * ```kotlin
 * @SharedQueue(Mutations::class)
 * override suspend fun remove(@QueueKey id: String): Unit = local.remove(id)
 * ```
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.BINARY)
public annotation class SharedQueue(
    val marker: KClass<*>,
)
