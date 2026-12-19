package com.keltam.kore.sample.notes

import com.keltam.kore.Description
import kotlinx.serialization.Serializable

/** Destino inicial de la app de escritorio. */
@Serializable
@Description(value = "Consulta y edita las notas.")
public data object NotesRoute

/** Guía de la sección Notas. */
@Serializable
public data object NotesHelpRoute
