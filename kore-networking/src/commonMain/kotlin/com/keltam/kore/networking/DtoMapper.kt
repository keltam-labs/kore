package com.keltam.kore.networking

/**
 * Marca una extensión de primer nivel que convierte un DTO o prepara el cuerpo de la petición.
 * Si hace falta un mapper, Kore lo busca por el retorno para una respuesta y por el receptor para un [Body].
 * Por ejemplo, `@DtoMapper fun NoteDto.toNote(): Note = Note(id, text)`.
 */
@Target(AnnotationTarget.FUNCTION)
@Retention(value = AnnotationRetention.BINARY)
public annotation class DtoMapper
