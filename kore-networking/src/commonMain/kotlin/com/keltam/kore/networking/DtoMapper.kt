package com.keltam.kore.networking

/**
 * Marks a top-level extension that converts a DTO or prepares a request body. Kore finds a DTO mapper by return type
 * for a response and by receiver for a [Body]. For example, `@DtoMapper fun NoteDto.toNote(): Note = Note(id,
 * text)`.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.BINARY)
public annotation class DtoMapper
