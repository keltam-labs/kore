package com.keltam.kore.speech

/** Turn state with the level and text available while listening. */
public data class VoiceModeState(
    val isOn: Boolean = false,
    val phase: VoiceModePhase = VoiceModePhase.Off,
    val level: Float? = null,
    val heard: String = "",
    val progress: Float? = null,
)

/** Current voice mode activity. */
public enum class VoiceModePhase {
    /** Voice mode is off. */
    Off,

    /** Preparing the recognizer before listening. */
    Preparing,

    /** Listening for the user to speak. */
    Listening,

    /** The user paused and the utterance is ending. */
    Transcribing,

    /** Waiting for a reply after sending the utterance. The microphone stays closed until `resume`. */
    Paused,
}
