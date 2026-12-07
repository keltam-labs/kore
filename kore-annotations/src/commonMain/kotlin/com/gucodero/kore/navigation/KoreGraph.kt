package com.gucodero.kore.navigation

/** Identifica un grafo y declara los guards y la Shell que comparte con sus destinos. */
public abstract class KoreGraph(
    public val guards: List<KoreGuardKey> = emptyList(),
    public val shell: KoreShellKey? = null,
)

/** Grafo predeterminado de las pantallas de Kore. */
public object Main : KoreGraph()

/** Identifica una Shell desde el módulo de rutas. */
public interface KoreShellKey

/** Identifica un guard desde el módulo de rutas. */
public interface KoreGuardKey
