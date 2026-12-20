package com.keltam.kore.networking

/**
 * Declares a GET request to [path] relative to the base URL, without a leading slash. Use placeholders such as
 * `{id}`, for example `@Get("notes/{id}")`. Only [Url] allows an empty path.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Get(
    val path: String = "",
)

/**
 * Declares a POST request to [path] relative to the base URL, without a leading slash. Use placeholders such as
 * `{id}`, for example `@Post("notes/{id}")`. Only [Url] allows an empty path.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Post(
    val path: String = "",
)

/**
 * Declares a PUT request to [path] relative to the base URL, without a leading slash. Use placeholders such as
 * `{id}`, for example `@Put("notes/{id}")`. Only [Url] allows an empty path.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Put(
    val path: String = "",
)

/**
 * Declares a PATCH request to [path] relative to the base URL, without a leading slash. Use placeholders such as
 * `{id}`, for example `@Patch("notes/{id}")`. Only [Url] allows an empty path.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Patch(
    val path: String = "",
)

/**
 * Declares a DELETE request to [path] relative to the base URL, without a leading slash. Use placeholders such as
 * `{id}`, for example `@Delete("notes/{id}")`. Only [Url] allows an empty path.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Delete(
    val path: String = "",
)

/**
 * Replaces a path placeholder with an encoded segment, for example `@Path id: String`. An empty [name] uses the
 * parameter name.
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Path(
    val name: String = "",
)

/**
 * Adds a query parameter, skipping null and repeating the name for each Iterable element. For example,
 * `@Query("tag") tags: List<String>`. An empty [name] uses the parameter name.
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Query(
    val name: String = "",
)

/**
 * Adds a header, skipping null, for example `@Header("If-Match") etag: String?`. An empty [name] uses the parameter
 * name.
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Header(
    val name: String = "",
)

/**
 * Sends the parameter as JSON through ContentNegotiation, for example `@Body note: NewNote`.
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Body

/**
 * Supplies a full URL for an HTTP method without a path, for example `@Url endpoint: String`.
 */
@Target(AnnotationTarget.VALUE_PARAMETER)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Url

/**
 * Adds fixed headers from [value], for example `@Headers("Accept: application/json")`.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Headers(
    vararg val value: String,
)
