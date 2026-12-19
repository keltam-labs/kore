package com.keltam.kore

/**
 * Marca una anotación de fuente de datos. Kore registra las clases que la llevan en Koin como `factory { }`.
 *
 * La anotación termina en `DS` y puede declararse en otro módulo Gradle. La clase debe terminar con el nombre de
 * su anotación y llevar una sola anotación de fuente de datos. Debe ser concreta, pública o `internal`,
 * no genérica ni `inner`, con un constructor primario público o `internal`.
 *
 * ```kotlin
 * @DataSource
 * @Target(AnnotationTarget.CLASS)
 * @Retention(AnnotationRetention.BINARY)
 * annotation class BluetoothDS
 *
 * @BluetoothDS
 * class PrinterBluetoothDS(private val adapter: BluetoothAdapter)
 * ```
 */
@Target(AnnotationTarget.ANNOTATION_CLASS)
@Retention(value = AnnotationRetention.BINARY)
public annotation class DataSource
