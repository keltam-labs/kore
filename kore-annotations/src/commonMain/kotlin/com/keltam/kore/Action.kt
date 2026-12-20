package com.keltam.kore

import kotlin.reflect.KClass

/**
 * Handles [intents] on a `@KoreModel`. The function must be public, may be `suspend` and can take the intent, a
 * trailing `Navigator`, both or neither.
 *
 * ```kotlin
 * @Action(UiIntent.Delete::class)
 * suspend fun delete(intent: UiIntent.Delete) { ... }
 *
 * @Action(UiIntent.Initialization::class, UiIntent.Retry::class)
 * suspend fun load() { ... }
 * ```
 *
 * Use [Description] on each intent class. Context parameters are unsupported. An intermediate sealed type covers all
 * its subtypes. A handler that takes several intents must accept a common supertype. At compile time Kore checks
 * that each intent reaches exactly one [Action], directly or through a sealed ancestor, and that every action is
 * reachable.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class Action(
    /** Intents handled by this function. The Kore symbol processor (kore-compiler) reads them. */
    vararg val intents: KClass<out UiIntent>,
    /** Serializable routes the action can navigate to. */
    val navigatesTo: Array<KClass<*>> = [],
    /** Result types the action can send when going back. */
    val returnsResult: Array<KClass<*>> = [],
    /** Allows the driver to discover and dispatch this action. The app can always run it. */
    val driver: Boolean = true,
)
