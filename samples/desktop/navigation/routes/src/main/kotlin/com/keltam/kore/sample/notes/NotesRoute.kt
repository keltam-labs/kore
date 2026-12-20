package com.keltam.kore.sample.notes

import com.keltam.kore.Description
import kotlinx.serialization.Serializable

/** Start destination of the desktop app. */
@Serializable
@Description(value = "View and edit notes.")
public data object NotesRoute

/** Help for the Notes section. */
@Serializable
public data object NotesHelpRoute
