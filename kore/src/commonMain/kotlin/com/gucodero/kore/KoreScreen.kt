package com.gucodero.kore

import com.gucodero.kore.navigation.KoreGraph
import com.gucodero.kore.navigation.Main
import kotlin.reflect.KClass

/** Registra un composable como destino. Recibe un ViewModel y puede tener otros parámetros con valor por defecto. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
public annotation class KoreScreen(
    val route: KClass<*>,
    val graph: KClass<out KoreGraph> = Main::class,
    val description: String = "",
    val kind: DestinationKind = DestinationKind.Screen,
)

/** Determina cómo presenta Navigation Compose el destino. */
public enum class DestinationKind { Screen, Dialog, BottomSheet }
