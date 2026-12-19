package com.keltam.kore.output

import kotlin.reflect.KClass

/** Ejecuta [action] con el dato si hay éxito y devuelve el mismo resultado. */
public inline fun <T, E> Output<T, E>.onSuccess(action: (T) -> Unit): Output<T, E> {
    if (this is Output.Success) {
        action(data)
    }
    return this
}

/** Ejecuta [action] con el error si hay un fallo y devuelve el mismo resultado. */
public inline fun <T, E> Output<T, E>.onFailure(action: (E) -> Unit): Output<T, E> {
    if (this is Output.Failure) {
        action(error)
    }
    return this
}

/**
 * Ejecuta [action] si hay un fallo cuyo error es del tipo [type] y devuelve el mismo resultado.
 *
 * Por ejemplo, `output.onFailure(NotesError.SinConexion::class) { mostrarAviso() }`. Recibe la clase en lugar de un
 * parámetro de tipo para conservar el tipo del resultado al encadenar.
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
