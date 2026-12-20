package com.keltam.kore

import kotlin.reflect.KClass

/**
 * Koin creates a new instance on each request through `factory { }`.
 *
 * Use a concrete, non-generic, non-inner class. Both the class and its primary constructor must be public or
 * `internal`. Kore registers the class under its own type and each supertype in [binds].
 *
 * Functions must be public or `internal`, top-level and unique by name in their package. Extensions, generics,
 * context parameters and `suspend` functions are unsupported. Kore registers the resolved return type, which may be
 * inferred but must be non-null and distinct from `Unit` and `Nothing`. Only classes support [binds].
 *
 * Koin resolves parameters with `get()` or `getOrNull()` for nullable types, passing the [Named] qualifier when
 * present. Default arguments retain their values. A nonblank [name] registers the dependency with `named("…")`.
 * Request it with [Named].
 *
 * Use a single registration annotation per declaration. Do not combine this annotation with other Kore registrations
 * or Koin Annotations' `@Single`, `@Factory` or `@KoinViewModel`. Kore checks for duplicate type and qualifier pairs
 * within each Gradle module, including [binds] supertypes and function return types.
 *
 * ```kotlin
 * @Factory(name = "iso")
 * fun isoFormatter(): DateFormatter = …
 * // factory<DateFormatter>(named("iso")) { isoFormatter() }
 * ```
 */
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Factory(
    /** Additional supertypes under which to register the class. */
    val binds: Array<KClass<*>> = [],
    /**
     * Koin registration name. An empty string leaves the registration unnamed. Kore rejects whitespace-only names.
     */
    val name: String = "",
)
