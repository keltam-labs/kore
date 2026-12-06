package com.gucodero.kore.ktorfit

/**
 * Una función que crea un `Ktorfit`. Kore la registra en Koin como `single<Ktorfit>` (sus parámetros se piden a Koin
 * con `get()`, como los del constructor de un `@KoreModel`) y la usa para crear las [Api]:
 *
 * - Sin [name] es la instancia por defecto: la usan las [Api] que no indican `ktorfit`.
 * - Con [name] es una instancia con qualifier (`named(name)`): la usan las `@Api(ktorfit = name)`.
 *
 * ```kotlin
 * @KtorfitInstance
 * fun apiKtorfit(httpClient: HttpClient): Ktorfit = ktorfit { baseUrl(API_URL); httpClient(httpClient) }
 *
 * @KtorfitInstance(name = AUTH_KTORFIT)
 * fun authKtorfit(httpClient: HttpClient): Ktorfit = ktorfit { baseUrl(AUTH_URL); httpClient(httpClient) }
 * ```
 *
 * Es una función de primer nivel, pública o `internal`, que no es de extensión ni genérica y devuelve `Ktorfit`. En la
 * app y sus features, cada nombre se declara una sola vez y hay una sola instancia por defecto: si no, la compilación
 * falla.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(AnnotationRetention.SOURCE)
public annotation class KtorfitInstance(
    /** El nombre de la instancia; vacío, la instancia por defecto. */
    val name: String = "",
)
