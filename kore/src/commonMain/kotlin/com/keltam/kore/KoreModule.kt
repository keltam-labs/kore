package com.keltam.kore

/**
 * Kore entry point in a feature module. Kore generates `val <Class>.koinModule: Module` with its registrations. The
 * app includes it by listing the class in [Kore.modules].
 *
 * ```kotlin
 * @KoreModule
 * class SessionsKore
 * ```
 *
 * The app must be able to instantiate the public class with `SessionsKore()` and access its `koinModule`. Kore also
 * generates `SessionsKoreManifest` ([KoreManifest]) so the app can verify that this module runs Kore.
 */
@Target(AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class KoreModule
