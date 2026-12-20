package com.keltam.kore.navigation

import kotlin.reflect.KClass

/** Overrides the graph shell for this screen. */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class InShell(
    val key: KClass<out KoreShellKey>,
)

/** Removes the graph shell for this screen. */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class NoShell

/** Overrides the graph transition for this screen. */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class WithTransition(
    val key: KClass<out KoreTransitionKey>,
)

/** Registers a composable that wraps the host and takes no context parameters. */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class KoreShell(
    val key: KClass<out KoreShellKey>,
)

/** Registers an object that implements a transition. */
@Target(AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class KoreTransition(
    val key: KClass<out KoreTransitionKey>,
)

/** Adds a navigation guard after the graph's guards. */
@Repeatable
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class Guarded(
    val key: KClass<out KoreGuardKey>,
)

/** Registers the implementation of a guard key in Koin. */
@Target(AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class KoreGuard(
    val key: KClass<out KoreGuardKey>,
)
