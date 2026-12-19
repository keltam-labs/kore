package com.keltam.kore.networking

/**
 * Marca una función de primer nivel que devuelve un `HttpClient`. Kore la registra como
 * `single<HttpClient>`, inyecta sus parámetros desde Koin y usa `named(name)` si [name] tiene valor.
 * La cadena vacía indica el cliente por defecto. Kore rechaza los nombres formados solo por espacios.
 * La función es pública o `internal`, sin receptor, parámetros de tipo ni parámetros de contexto.
 * No puede ser `suspend`.
 * La app y sus features comparten una instancia por defecto y una por cada nombre.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.SOURCE)
public annotation class HttpClientInstance(
    public val name: String = "",
)
