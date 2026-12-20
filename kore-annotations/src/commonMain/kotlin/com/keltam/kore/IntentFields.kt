package com.keltam.kore

/** Describes a class or property in the Kore spec. */
@Target(AnnotationTarget.CLASS, AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Description(
    val value: String,
)

/** Inclusive lower bound for an integer field. */
@Target(AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Min(
    val value: Long,
)

/** Inclusive upper bound for an integer field. */
@Target(AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Max(
    val value: Long,
)

/** Finite inclusive lower bound for a decimal field. */
@Target(AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.BINARY)
public annotation class DecimalMin(
    val value: Double,
)

/** Finite inclusive upper bound for a decimal field. */
@Target(AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.BINARY)
public annotation class DecimalMax(
    val value: Double,
)

/** Inclusive string length bounds in Unicode code points. */
@Target(AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Length(
    val min: Int = 0,
    val max: Int = Int.MAX_VALUE,
)

/**
 * Searches the string using the common subset of Kotlin Regex and ECMA-262 that Kore checks at compile time. Engine
 * extensions such as flags, backreferences and lookaround are unsupported. The same field requires `@Length(max =
 * …)`, for example `@Length(max = 100)`. KSP rejects unbounded repetition of groups with nested quantifiers or
 * potentially overlapping alternatives. `\s` and `\S` use [Char.isWhitespace]. Kore skips the search if [Length] or
 * [NotBlank] fails on this field.
 */
@Target(AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Pattern(
    val regex: String,
)

/** Inclusive bounds on the number of elements in a list or set. */
@Target(AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.BINARY)
public annotation class Size(
    val min: Int = 0,
    val max: Int = Int.MAX_VALUE,
)

/**
 * Requires at least one character for which [Char.isWhitespace] returns `false`. The schema lists the same
 * whitespace characters as `\s` in [Pattern].
 */
@Target(AnnotationTarget.PROPERTY)
@Retention(value = AnnotationRetention.BINARY)
public annotation class NotBlank
