package com.gucodero.kore

/**
 * Pide una dependencia de Koin con el nombre [value], usando `get(named("…"))`.
 *
 * Va en un parámetro de constructor o de una función registrada con [Single], [Factory] o `@KtorfitInstance`.
 * El `@Named` de Koin Annotations sigue funcionando.
 *
 * ```kotlin
 * @Single
 * class ReportWriter(@Named("iso") private val formatter: DateFormatter)
 * // single { ReportWriter(formatter = get(named("iso"))) }
 * ```
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(AnnotationRetention.BINARY)
public annotation class Named(
    /** El nombre de la dependencia que se pide a Koin. */
    val value: String,
)
