package com.gucodero.kore.fixtures.notes.data

import com.gucodero.kore.DataSource

/** Una anotación de fuente que también usa la app desde su dependencia compilada. */
@DataSource
@Target(AnnotationTarget.CLASS)
@Retention(AnnotationRetention.BINARY)
public annotation class MemoryDS

@MemoryDS
public class NotesMemoryDS()
