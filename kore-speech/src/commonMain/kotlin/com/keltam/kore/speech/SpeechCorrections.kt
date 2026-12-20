package com.keltam.kore.speech

/** Transcript transformation that the app can inject into controllers. */
public fun interface SpeechCorrections {
    /** Returns the text to display as a partial or final result. */
    public fun correct(text: String): String

    public companion object {
        /** Keeps the recognizer output unchanged. */
        public val Identity: SpeechCorrections = SpeechCorrections { it }
    }
}
