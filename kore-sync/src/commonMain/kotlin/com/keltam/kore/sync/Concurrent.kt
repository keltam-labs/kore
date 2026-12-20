package com.keltam.kore.sync

/**
 * Bypasses the queue for one suspending repository function or all such functions in an implementation.
 *
 * ```kotlin
 * @Concurrent
 * override suspend fun refresh(): Unit = remote.refresh()
 * ```
 */
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Concurrent
