package com.keltam.kore

/**
 * Marca el composable del tema de la app. `kore new screen` lo usa en las previews de las pantallas
 * nuevas. `kore init` genera la raíz de la app con `MaterialTheme`. Para aplicar tu tema,
 * reemplaza `MaterialTheme` a mano en `App.kt`.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class KoreTheme
