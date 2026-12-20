package com.keltam.kore

/**
 * Marks a data source annotation. Kore registers annotated classes in Koin as `factory { }`. The annotation name
 * ends in `DS` and may come from another Gradle module. The class name must end with its sole data source annotation
 * name. Use a concrete, non-generic, non-inner class. Both the class and its primary constructor must be public or
 * `internal`.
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
