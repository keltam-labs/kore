package com.keltam.kore.sync

import kotlin.reflect.KClass

/**
 * Shares a queue across functions using the same [marker] class, even in different repositories. [QueueKey]
 * parameters add their values to the shared key.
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
