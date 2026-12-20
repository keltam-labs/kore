package com.keltam.kore.sample.notes.domain.error

/** A failed note operation can retain its cause for diagnostics. */
data class NotesError(
    val cause: Throwable? = null,
)
