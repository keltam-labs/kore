package com.keltam.kore.sync

/**
 * Adds a parameter value to the queue key. Multiple annotated parameters combine in signature order. Equality and
 * hash codes must remain stable while waiting and running.
 *
 * ```kotlin
 * override suspend fun save(@QueueKey id: String, text: String): Unit = local.save(id, text)
 * ```
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(value = AnnotationRetention.BINARY)
public annotation class QueueKey
