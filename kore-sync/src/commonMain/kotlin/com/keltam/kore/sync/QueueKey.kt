package com.keltam.kore.sync

/**
 * Añade el valor de un parámetro a la clave de cola. Varios parámetros anotados se combinan
 * en el orden de la firma. Su igualdad y su hash se mantienen durante la llamada y la espera.
 *
 * ```kotlin
 * override suspend fun save(@QueueKey id: String, text: String): Unit = local.save(id, text)
 * ```
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(value = AnnotationRetention.BINARY)
public annotation class QueueKey
