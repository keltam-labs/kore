package com.keltam.kore.output

/** Transforma el dato de un éxito con [transform] y conserva el fallo original. */
public inline fun <T, E, R> Output<T, E>.map(transform: (T) -> R): Output<R, E> = when (this) {
    is Output.Success -> Output.Success(data = transform(data))
    is Output.Failure -> this
}

/** Transforma el error de un fallo con [transform] y conserva el éxito original. */
public inline fun <T, E, F> Output<T, E>.mapFailure(transform: (E) -> F): Output<T, F> = when (this) {
    is Output.Success -> this
    is Output.Failure -> Output.Failure(error = transform(error))
}

/** Transforma con [transform] cada elemento de la lista de un éxito y conserva el fallo original. */
public inline fun <T, E, R> Output<List<T>, E>.mapEach(transform: (T) -> R): Output<List<R>, E> =
    map { it.map(transform = transform) }

/** Continúa un éxito con la operación [transform] y propaga el fallo original. */
public inline fun <T, E, R> Output<T, E>.flatMap(transform: (T) -> Output<R, E>): Output<R, E> = when (this) {
    is Output.Success -> transform(data)
    is Output.Failure -> this
}

/** Devuelve el valor de [onSuccess] para un éxito o el de [onFailure] para un fallo. */
public inline fun <T, E, R> Output<T, E>.fold(
    onSuccess: (T) -> R,
    onFailure: (E) -> R,
): R = when (this) {
    is Output.Success -> onSuccess(data)
    is Output.Failure -> onFailure(error)
}

/** Sustituye el dato de un éxito por [Unit] y conserva el fallo original. */
public fun <T, E> Output<T, E>.toUnit(): Output<Unit, E> = map { }
