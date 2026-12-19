package com.keltam.kore

import com.keltam.kore.navigation.KoreGraph
import com.keltam.kore.navigation.Main
import kotlin.reflect.KClass

/**
 * Registra un composable como destino. La función `<X>Screen` usa `Stateful<XViewModel>` y solo admite
 * parámetros con valor por defecto. En el mismo paquete, `<X>ViewModel` lleva `@KoreModel`.
 *
 * Usa [Description] en la clase de [route] para describir la pantalla.
 * El composable no admite parámetros de contexto.
 *
 * @property deepLink patrón relativo con segmentos literales y marcadores `{campo}`. Es obligatorio en
 * pantallas de tipo [DestinationKind.Screen], que también pueden optar por [NO_LINK].
 * Los campos sin valor por defecto deben aparecer como marcadores en el camino. La query admite
 * los campos con valor por defecto que no estén en el camino. Al resolver, gana el literal en el
 * primer segmento en el que dos patrones coincidentes difieren entre literal y marcador.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class KoreScreen(
    val route: KClass<*>,
    val graph: KClass<out KoreGraph> = Main::class,
    val kind: DestinationKind = DestinationKind.Screen,
    val deepLink: String = "",
    /**
     * Permite al driver consultar este destino, abrirlo directamente y despachar sus intents.
     * Una acción permitida, un redirect o Atrás pueden activar el destino aunque esté excluido.
     * En ese caso el driver solo identifica el host como excluido.
     */
    val driver: Boolean = true,
) {
    public companion object {
        /** Excluye el destino de la resolución por URL. */
        public const val NO_LINK: String = "!no-link"
    }
}

/** Determina cómo presenta Navigation Compose el destino. */
public enum class DestinationKind { Screen, Dialog, BottomSheet }
