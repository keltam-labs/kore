package com.keltam.kore

/**
 * Pide una dependencia de Koin con el nombre [value], usando `get(named("…"))`.
 *
 * Va en un parámetro del constructor de un ViewModel, caso de uso, repositorio, fuente de datos o clase con
 * [Single] o [Factory]. También va en parámetros de funciones con [Single], [Factory] o `@HttpClientInstance`.
 * Si [value] es la cadena vacía, se pide sin calificador. Kore rechaza los nombres formados solo por espacios.
 * Para tipos que admiten null se usa `getOrNull`.
 * Los parámetros con valor por defecto conservan ese valor. El `@Named` de Koin Annotations sigue funcionando.
 *
 * ```kotlin
 * @Single
 * class ReportWriter(@Named("iso") private val formatter: DateFormatter)
 * // single { ReportWriter(formatter = get(named("iso"))) }
 * ```
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Named(
    /** El nombre de la dependencia que se pide a Koin. */
    val value: String,
)
