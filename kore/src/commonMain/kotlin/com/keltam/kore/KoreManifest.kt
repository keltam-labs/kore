package com.keltam.kore

/**
 * Generated marker showing that a [KoreModule] runs Kore. Kore annotates `<Entry>Manifest` in the [KoreModule]
 * package. The app's [Kore] checks that each listed feature is a dependency and runs the processor. The class may
 * also declare HTTP clients for cross-module validation. Binary retention lets the app read the compiled marker from
 * the classpath.
 */
@Target(AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.BINARY)
@KoreInternalApi
public annotation class KoreManifest
