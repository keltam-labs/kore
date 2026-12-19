package com.keltam.kore

/**
 * Marca el composable del tema de la app. La CLI lo usa en las previews de las pantallas nuevas
 * y en la raíz de la app que genera.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
public annotation class KoreTheme
