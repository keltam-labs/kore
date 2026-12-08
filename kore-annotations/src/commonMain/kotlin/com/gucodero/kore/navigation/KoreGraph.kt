package com.gucodero.kore.navigation

/** Identifica un grafo y declara sus hosts y los valores que comparten sus destinos. */
public abstract class KoreGraph(
    public val guards: List<KoreGuardKey> = emptyList(),
    public val shell: KoreShellKey? = null,
    public val transition: KoreTransitionKey? = null,
    public val host: KoreHostKey = MainHost,
    public val compactHost: KoreHostKey? = null,
)

/** Grafo predeterminado de las pantallas de Kore. */
public object Main : KoreGraph()

/** Identifica una Shell desde el módulo de rutas. */
public interface KoreShellKey

/** Identifica un guard desde el módulo de rutas. */
public interface KoreGuardKey

/** Identifica un host desde el módulo de rutas. */
public interface KoreHostKey {
    /** Identificador único de la clave. Puede omitirse si el driver conoce su nombre calificado. */
    public val serialName: String? get() = null
}

/** Host predeterminado de Kore. */
public object MainHost : KoreHostKey {
    override val serialName: String = "com.gucodero.kore.navigation.MainHost"
}

/** Identifica una transición desde el módulo de rutas. */
public interface KoreTransitionKey

public object Fade : KoreTransitionKey
public object SlideHorizontal : KoreTransitionKey
public object SlideVertical : KoreTransitionKey
public object None : KoreTransitionKey
