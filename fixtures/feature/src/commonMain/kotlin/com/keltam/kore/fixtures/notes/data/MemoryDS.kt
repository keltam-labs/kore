package com.keltam.kore.fixtures.notes.data

import com.keltam.kore.DataSource

/** A data source annotation the app also uses through its compiled dependency. */
@DataSource
@Target(AnnotationTarget.CLASS)
@Retention(value = AnnotationRetention.BINARY)
public annotation class MemoryDS

@MemoryDS
public class NotesMemoryDS
