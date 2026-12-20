package com.keltam.kore.output

import kotlin.reflect.KClass

/** Runs [action] with the data on success and returns the same result. */
public inline fun <T, E> Output<T, E>.onSuccess(action: (T) -> Unit): Output<T, E> {
    if (this is Output.Success) {
        action(data)
    }
    return this
}

/** Runs [action] with the error on failure and returns the same result. */
public inline fun <T, E> Output<T, E>.onFailure(action: (E) -> Unit): Output<T, E> {
    if (this is Output.Failure) {
        action(error)
    }
    return this
}

/**
 * Runs [action] for failures whose error matches [type] and returns the same result. For example,
 * `output.onFailure(NotesError.Offline::class) { showWarning() }`. Passing the class explicitly preserves the result
 * type when chaining calls.
 */
public inline fun <T, E, F : Any> Output<T, E>.onFailure(
    type: KClass<F>,
    action: (F) -> Unit,
): Output<T, E> {
    if (this is Output.Failure && type.isInstance(value = error)) {
        @Suppress("UNCHECKED_CAST")
        action(error as F)
    }
    return this
}
