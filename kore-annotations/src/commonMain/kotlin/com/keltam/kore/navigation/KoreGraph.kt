package com.keltam.kore.navigation

/** Identifies a graph and declares its hosts and shared destination settings. */
public abstract class KoreGraph(
    public val guards: List<KoreGuardKey> = emptyList(),
    public val shell: KoreShellKey? = null,
    public val transition: KoreTransitionKey? = null,
    public val host: KoreHostKey = MainHost,
    public val compactHost: KoreHostKey? = null,
)

/** Default graph for Kore screens. */
public object Main : KoreGraph()

/** Identifies a shell from the routes module. */
public interface KoreShellKey

/** Identifies a navigation guard from the routes module. */
public interface KoreGuardKey

/** Identifies a host from the routes module. */
public interface KoreHostKey {
    /** Unique key ID. Optional when the driver knows the fully qualified name. */
    public val serialName: String? get() = null
}

/** Default Kore host. */
public object MainHost : KoreHostKey {
    override val serialName: String = "com.keltam.kore.navigation.MainHost"
}

/** Identifies a transition from the routes module. */
public interface KoreTransitionKey

public object Fade : KoreTransitionKey

public object SlideHorizontal : KoreTransitionKey

public object SlideVertical : KoreTransitionKey

public object None : KoreTransitionKey
