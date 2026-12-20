package com.keltam.kore

/**
 * Marks the app theme composable. `kore new screen` uses it in new screen previews. `kore init` generates the app
 * root with `MaterialTheme`. Replace `MaterialTheme` manually in `App.kt` to apply your theme.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class KoreTheme
