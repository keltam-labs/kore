package com.gucodero.kore

/**
 * El punto de entrada de Kore en un módulo Gradle de feature. Kore genera `val <Clase>.koinModule: Module` con sus
 * [KoreModel] (y, con kore-ktorfit, sus APIs); la app lo suma listando la clase en [Kore.modules].
 *
 * ```kotlin
 * @KoreModule
 * class SessionsKore
 * ```
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
public annotation class KoreModule
