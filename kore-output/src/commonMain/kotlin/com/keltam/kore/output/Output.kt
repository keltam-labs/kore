package com.keltam.kore.output

/**
 * Operation result containing data of type [T] or an app error of type [E]. For example, a repository may return
 * `Output<List<Note>, NotesError>`.
 */
public sealed interface Output<out T, out E> {
    /** Operation completed with [data]. */
    public data class Success<out T>(
        public val data: T,
    ) : Output<T, Nothing>

    /** Operation failed with [error]. */
    public data class Failure<out E>(
        public val error: E,
    ) : Output<Nothing, E>
}
