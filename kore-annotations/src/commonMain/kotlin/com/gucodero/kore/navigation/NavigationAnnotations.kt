package com.gucodero.kore.navigation

import kotlin.reflect.KClass

/** Cambia la Shell del grafo para esta pantalla. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
public annotation class InShell(val key: KClass<out KoreShellKey>)

/** Quita la Shell del grafo para esta pantalla. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
public annotation class NoShell

/** Cambia la transición del grafo para esta pantalla. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
public annotation class WithTransition(val key: KClass<out KoreTransitionKey>)

/** Registra un composable que envuelve al host. */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
public annotation class KoreShell(val key: KClass<out KoreShellKey>)

/** Registra un objeto que implementa una transición. */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.SOURCE)
public annotation class KoreTransition(val key: KClass<out KoreTransitionKey>)
