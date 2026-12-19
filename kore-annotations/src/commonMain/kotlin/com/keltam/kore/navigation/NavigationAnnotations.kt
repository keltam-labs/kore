package com.keltam.kore.navigation

import kotlin.reflect.KClass

/** Cambia la Shell del grafo para esta pantalla. */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class InShell(
    val key: KClass<out KoreShellKey>,
)

/** Quita la Shell del grafo para esta pantalla. */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class NoShell

/** Cambia la transición del grafo para esta pantalla. */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class WithTransition(
    val key: KClass<out KoreTransitionKey>,
)

/** Registra un composable sin parámetros de contexto que envuelve al host. */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class KoreShell(
    val key: KClass<out KoreShellKey>,
)

/** Registra un objeto que implementa una transición. */
@Target(AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class KoreTransition(
    val key: KClass<out KoreTransitionKey>,
)

/** Agrega un guard después de los guards del grafo. */
@Repeatable
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class Guarded(
    val key: KClass<out KoreGuardKey>,
)

/** Registra en Koin la implementación de una clave de guard. */
@Target(AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class KoreGuard(
    val key: KClass<out KoreGuardKey>,
)
