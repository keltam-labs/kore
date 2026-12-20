package com.keltam.kore

/**
 * Marks APIs exposed solely for generated code, kore-compose and tests. These include intent dispatch hooks, intent
 * reader startup, the state initialization flag, per-key queues and their Koin module. Also covers module hints and
 * manifests, the intent decoder, navigation spec assembly and MCP bridge startup. Generated code opts in
 * automatically. Other callers need `@OptIn(KoreInternalApi::class)`. These APIs may change without notice between
 * releases.
 */
@RequiresOptIn(
    message = "Internal Kore API for generated code, kore-compose and tests.",
    level = RequiresOptIn.Level.ERROR,
)
@Retention(value = AnnotationRetention.BINARY)
@Target(AnnotationTarget.CLASS, AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY)
public annotation class KoreInternalApi
