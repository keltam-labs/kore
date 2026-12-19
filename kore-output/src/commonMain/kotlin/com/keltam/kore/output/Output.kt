package com.keltam.kore.output

/**
 * Resultado de una operación que devuelve un dato de tipo [T] o un error de la app de tipo [E].
 *
 * Por ejemplo, un repositorio puede devolver `Output<List<Note>, NotesError>`.
 */
public sealed interface Output<out T, out E> {
    /** Operación completada con [data]. */
    public data class Success<out T>(
        public val data: T,
    ) : Output<T, Nothing>

    /** Operación fallida con [error]. */
    public data class Failure<out E>(
        public val error: E,
    ) : Output<Nothing, E>
}
