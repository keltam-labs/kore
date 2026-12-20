package com.keltam.kore.networking

/**
 * Marks a top-level function returning an `HttpClient`. Kore registers it as `single<HttpClient>`, injects
 * parameters from Koin and uses `named(name)` for a nonempty [name]. An empty string selects the default client.
 * Kore rejects whitespace-only names. The function must be public or `internal`, with no receiver, type parameters,
 * context parameters or `suspend` modifier. The app and its feature modules share one default instance and one per
 * name.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class HttpClientInstance(
    public val name: String = "",
)
