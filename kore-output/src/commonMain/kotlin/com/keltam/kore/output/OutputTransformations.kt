package com.keltam.kore.output

/** Maps success data with [transform] and preserves the original failure. */
public inline fun <T, E, R> Output<T, E>.map(transform: (T) -> R): Output<R, E> = when (this) {
    is Output.Success -> Output.Success(data = transform(data))
    is Output.Failure -> this
}

/** Maps the error with [transform] and preserves the original success. */
public inline fun <T, E, F> Output<T, E>.mapFailure(transform: (E) -> F): Output<T, F> = when (this) {
    is Output.Success -> this
    is Output.Failure -> Output.Failure(error = transform(error))
}

/** Maps each element of a successful list with [transform] and preserves the original failure. */
public inline fun <T, E, R> Output<List<T>, E>.mapEach(transform: (T) -> R): Output<List<R>, E> =
    map { it.map(transform = transform) }

/** Continues a success with [transform] and propagates the original failure. */
public inline fun <T, E, R> Output<T, E>.flatMap(transform: (T) -> Output<R, E>): Output<R, E> = when (this) {
    is Output.Success -> transform(data)
    is Output.Failure -> this
}

/** Returns the value of [onSuccess] on success or [onFailure] on failure. */
public inline fun <T, E, R> Output<T, E>.fold(
    onSuccess: (T) -> R,
    onFailure: (E) -> R,
): R = when (this) {
    is Output.Success -> onSuccess(data)
    is Output.Failure -> onFailure(error)
}

/** Replaces success data with [Unit] and preserves the original failure. */
public fun <T, E> Output<T, E>.toUnit(): Output<Unit, E> = map { }
