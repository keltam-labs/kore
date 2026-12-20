package com.keltam.kore.sample.notes

import com.keltam.kore.Description
import com.keltam.kore.navigation.KoreGuardKey
import kotlinx.serialization.Serializable

/** The desktop host opens the About destination from Notes. */
@Serializable
@Description(value = "Check server status and reset notes.")
public data object AboutRoute

/** Server details in the About section. */
@Serializable
@Description(value = "Learn how the desktop sample server works.")
public data object ServerInfoRoute

/** Allows navigation to server details when the sample server responds. */
public object ServerAvailable : KoreGuardKey
