package com.keltam.kore

import kotlin.reflect.KClass

/**
 * Kore entry point in the Gradle module that starts Koin (the app). Kore generates `val <Class>.koinModules:
 * List<Module>` containing this module's Koin registrations followed by the Koin module of each [KoreModule] in
 * [modules].
 *
 * ```kotlin
 * @Kore(modules = [SessionsKore::class])
 * class AppKore
 *
 * startKoin { modules(AppKore().koinModules) }
 * ```
 *
 * To use the generated `startKore()`, remove this annotation and mark the app with `kore { app() }` or
 * `kore.app=true` for manual KSP configuration.
 *
 * Use a public or `internal` concrete class with a no-argument constructor such as `AppKore()`. At compile time Kore
 * checks each [KoreModule] in [modules] for a [KoreManifest]. A missing manifest means the app lacks the dependency
 * or the module skips the processor. Each Gradle module has exactly one entry point, either [Kore] or [KoreModule].
 */
@Target(AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class Kore(
    /** Feature [KoreModule] entries the app adds to its Koin modules. */
    val modules: Array<KClass<*>> = [],
)
