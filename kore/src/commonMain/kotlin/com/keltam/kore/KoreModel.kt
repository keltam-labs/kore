package com.keltam.kore

/**
 * View model registered in Koin (`viewModel { }`) with automatic intent dispatch. Use a concrete public or
 * `internal` subclass of [KoreViewModel] with a `sealed` intent and one [Action] per intent. Kore generates
 * `dispatch<ViewModel>Intent` in the same package. Its `when (intent)` calls each [Action]. Kore binds it at
 * construction through [KoreViewModel.bindKoreIntents], so no manual `handleIntent` is needed. Tests in the same
 * Gradle module can bind this `internal` function.
 *
 * Enclosing classes must be public or `internal`. Their names combined with the view model name must be unique among
 * view models in the package. Koin calls the primary constructor, resolving parameters with `get()` or `getOrNull()`
 * for nullable types and passing any [Named] qualifier. Default arguments keep their values. Violations produce a
 * compile-time `[Kore]` error on the offending symbol.
 */
@Target(AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.BINARY)
public annotation class KoreModel
