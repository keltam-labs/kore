package com.gucodero.kore

/**
 * El punto de entrada de Kore en un módulo Gradle de feature. Kore genera `val <Clase>.koinModule: Module` con sus
 * [KoreModel] (y, con `kore-ktorfit`, sus instancias de Ktorfit y sus APIs); la app lo suma listando la clase en [Kore.modules].
 *
 * ```kotlin
 * @KoreModule
 * class SessionsKore
 * ```
 *
 * Debe ser pública y crearse con `SessionsKore()`: la app la lista y usa su `koinModule`. Junto a ella, Kore genera
 * `SessionsKoreManifest` ([KoreManifest]), que la app lee para comprobar que este módulo corre Kore.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
public annotation class KoreModule
