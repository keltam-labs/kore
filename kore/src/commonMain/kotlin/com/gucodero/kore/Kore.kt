package com.gucodero.kore

import kotlin.reflect.KClass

/**
 * El punto de entrada de Kore en el módulo que arranca Koin (la app). Kore genera
 * `val <Clase>.koinModules: List<Module>`: el módulo de Koin de este módulo Gradle (sus [KoreModel] y, con
 * kore-ktorfit, sus APIs) seguido del de cada [KoreModule] de [modules].
 *
 * ```kotlin
 * @Kore(modules = [SessionsKore::class])
 * class AppKore
 *
 * startKoin { modules(AppKore().koinModules) }
 * ```
 *
 * Cada módulo Gradle tiene un solo punto de entrada: [Kore] o [KoreModule], nunca los dos.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
public annotation class Kore(
    /** Los [KoreModule] de los módulos Gradle de feature que la app suma a su lista de módulos de Koin. */
    val modules: Array<KClass<*>> = [],
)
