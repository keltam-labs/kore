package com.keltam.kore.sample.notes.domain.error

/** La operación de notas falla y puede conservar la causa para el diagnóstico. */
data class NotesError(
    val cause: Throwable? = null,
)
