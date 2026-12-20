package com.keltam.kore

/**
 * Requests a Koin dependency named [value] with `get(named("…"))`. Use on constructor parameters of view models, use
 * cases, repositories, data sources and classes annotated with [Single] or [Factory]. Also applies to parameters of
 * [Single], [Factory] and `@HttpClientInstance` functions. An empty [value] requests an unqualified dependency. Kore
 * rejects whitespace-only names. Nullable types use `getOrNull`. Default arguments retain their values. Koin
 * Annotations' `@Named` also works.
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
    /** Name of the dependency requested from Koin. */
    val value: String,
)
