package com.keltam.kore

import kotlin.reflect.KClass

/**
 * La función de un `@KoreModel` que atiende los intents [intents]. Puede ser `suspend`, debe ser pública (ni
 * `internal` ni `private`) y puede recibir el intent, un `Navigator` al final, o nada:
 *
 * ```kotlin
 * @Action(UiIntent.Delete::class)
 * suspend fun delete(intent: UiIntent.Delete) { ... }
 *
 * @Action(UiIntent.Initialization::class, UiIntent.Retry::class)
 * suspend fun load() { ... }
 * ```
 *
 * La función no admite parámetros de contexto.
 * Cada intent puede ser un sealed intermedio: cubre a todos sus subtipos. Si la función atiende varios intents y
 * recibe el intent, el parámetro es un supertipo común a todos.
 *
 * Al compilar, Kore comprueba que cada intent del `@KoreModel` tenga exactamente una [Action] (la suya o la de un
 * sealed que lo contiene) y que ninguna quede sin alcanzarse.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
public annotation class Action(
    /** Los intents que atiende la función. Los lee el procesador de Kore (kore-compiler). */
    vararg val intents: KClass<out UiIntent>,
    /** Qué hace la acción, para el Kore spec. */
    val description: String = "",
    /** Las rutas serializables a las que puede navegar la acción. */
    val navigatesTo: Array<KClass<*>> = [],
    /** Los tipos de resultado que puede enviar al volver. */
    val returnsResult: Array<KClass<*>> = [],
    /** Permite descubrir y despachar esta acción desde el driver. La app puede seguir ejecutándola. */
    val driver: Boolean = true,
)
