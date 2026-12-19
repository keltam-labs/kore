package com.keltam.kore.networking

/**
 * Declara una petición GET a [path], relativa a la URL base y sin barra inicial, con marcadores como `{id}`.
 * La ruta queda vacía solo con [Url]. Por ejemplo, `@Get("notes/{id}")`.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Get(
    val path: String = "",
)

/**
 * Declara una petición POST a [path], relativa a la URL base y sin barra inicial, con marcadores como `{id}`.
 * La ruta queda vacía solo con [Url]. Por ejemplo, `@Post("notes/{id}")`.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Post(
    val path: String = "",
)

/**
 * Declara una petición PUT a [path], relativa a la URL base y sin barra inicial, con marcadores como `{id}`.
 * La ruta queda vacía solo con [Url]. Por ejemplo, `@Put("notes/{id}")`.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Put(
    val path: String = "",
)

/**
 * Declara una petición PATCH a [path], relativa a la URL base y sin barra inicial, con marcadores como `{id}`.
 * La ruta queda vacía solo con [Url]. Por ejemplo, `@Patch("notes/{id}")`.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Patch(
    val path: String = "",
)

/**
 * Declara una petición DELETE a [path], relativa a la URL base y sin barra inicial, con marcadores como `{id}`.
 * La ruta queda vacía solo con [Url]. Por ejemplo, `@Delete("notes/{id}")`.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Delete(
    val path: String = "",
)

/**
 * Sustituye un marcador de la ruta por un segmento codificado. Por ejemplo, `@Path id: String`.
 * Si [name] está vacío, usa el nombre del parámetro.
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Path(
    val name: String = "",
)

/**
 * Agrega un parámetro de consulta. Omite null y repite el nombre por cada elemento de un Iterable.
 * Por ejemplo, `@Query("tag") tags: List<String>`.
 * Si [name] está vacío, usa el nombre del parámetro.
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Query(
    val name: String = "",
)

/**
 * Agrega una cabecera y omite null. Por ejemplo, `@Header("If-Match") etag: String?`.
 * Si [name] está vacío, usa el nombre del parámetro.
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Header(
    val name: String = "",
)

/**
 * Envía el parámetro como JSON mediante ContentNegotiation. Por ejemplo, `@Body note: NewNote`.
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Body

/**
 * Usa una URL completa con un método HTTP sin ruta. Por ejemplo, `@Url endpoint: String`.
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Url

/**
 * Agrega las cabeceras fijas de [value]. Por ejemplo, `@Headers("Accept: application/json")`.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Headers(
    vararg val value: String,
)
