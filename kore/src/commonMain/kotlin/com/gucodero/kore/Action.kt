package com.gucodero.kore

import com.gucodero.kore.handler.UiIntent
import kotlin.reflect.KClass

/**
 * La función de un [KoreModel] que atiende los intents [intents]. Puede ser `suspend`, debe ser pública (ni
 * `internal` ni `private`) y recibe el intent o nada:
 *
 * ```kotlin
 * @Action(UiIntent.Delete::class)
 * suspend fun delete(intent: UiIntent.Delete) { ... }
 *
 * @Action(UiIntent.Initialization::class, UiIntent.Retry::class)
 * suspend fun load() { ... }
 * ```
 *
 * Cada intent puede ser un sealed intermedio: cubre a todos sus subtipos. Si la función atiende varios intents y
 * recibe el intent, el parámetro es un supertipo común a todos.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
public annotation class Action(
    /** Los intents que atiende la función. Los lee el procesador de Kore (kore-compiler). */
    vararg val intents: KClass<out UiIntent>,
)
