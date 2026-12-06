package com.gucodero.kore

import kotlin.reflect.KClass

/**
 * El punto de entrada de Kore en el módulo que arranca Koin (la app). Kore genera
 * `val <Clase>.koinModules: List<Module>`: el módulo de Koin de este módulo Gradle (sus [KoreModel] y, con
 * `kore-ktorfit`, sus instancias de Ktorfit y sus APIs) seguido del de cada [KoreModule] de [modules].
 *
 * ```kotlin
 * @Kore(modules = [SessionsKore::class])
 * class AppKore
 *
 * startKoin { modules(AppKore().koinModules) }
 * ```
 *
 * Para usar la función generada `startKore()`, quita esta anotación y marca la app con `kore { app() }`
 * o con `kore.app=true` si configuras KSP a mano.
 *
 * Puede ser pública o `internal`, y se crea con `AppKore()`: es una clase concreta con un constructor sin parámetros.
 * Al compilar, Kore comprueba que cada [KoreModule] de [modules] tenga su manifiesto ([KoreManifest]): si falta, su
 * módulo Gradle no es una dependencia de la app o no corre el procesador.
 *
 * Cada módulo Gradle tiene un solo punto de entrada: [Kore] o [KoreModule], nunca los dos.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
public annotation class Kore(
    /** Los [KoreModule] de los módulos Gradle de feature que la app suma a su lista de módulos de Koin. */
    val modules: Array<KClass<*>> = [],
)
