package com.gucodero.kore.ktorfit

/**
 * Una interfaz de Ktorfit que Kore registra en Koin como `single`, creada con un `Ktorfit` declarado con
 * [KtorfitInstance]: `single<NotesApi> { get<Ktorfit>().createNotesApi() }`.
 *
 * Sin [ktorfit] usa la instancia por defecto. Con [ktorfit] usa la instancia con ese nombre, por ejemplo la que apunta
 * a otro servidor:
 *
 * ```kotlin
 * @Api(ktorfit = AUTH_KTORFIT)
 * interface SessionApi { … }
 * ```
 *
 * **Alias.** Una anotación propia que lleva `@Api` hace lo mismo que ella, sin repetir el nombre de la instancia en
 * cada interfaz:
 *
 * ```kotlin
 * @Api(ktorfit = AUTH_KTORFIT)
 * annotation class AuthApi
 *
 * @AuthApi
 * interface SessionApi { … }
 * ```
 *
 * El alias puede declararse en otro módulo Gradle: por eso `@Api` tiene retención binaria, y Kore la lee del alias ya
 * compilado. Una interfaz lleva una sola: `@Api` o un alias.
 *
 * La interfaz es de primer nivel (Ktorfit genera `create<Interfaz>()` en su paquete). La instancia que pide puede
 * declararse en el mismo módulo Gradle, en otra feature o en la app; si no está en ninguno, la compilación de la app
 * falla.
 */
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
public annotation class Api(
    /** El nombre de la [KtorfitInstance] que la crea; vacío, la instancia por defecto. */
    val ktorfit: String = "",
)
