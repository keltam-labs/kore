package com.keltam.kore.fixtures.notes.data

import com.keltam.kore.DataSource

/** Una anotación de fuente que también usa la app desde su dependencia compilada. */
@DataSource
@Target(AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.BINARY)
public annotation class MemoryDS

@MemoryDS
public class NotesMemoryDS
