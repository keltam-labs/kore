package com.gucodero.kore.speech

/** Transformación de texto reconocido que la app puede inyectar en los controladores. */
public fun interface SpeechCorrections {
    /** Devuelve el texto que se presentará como parcial o final. */
    public fun correct(text: String): String

    public companion object {
        /** Conserva el texto tal como llegó del reconocedor. */
        public val Identity: SpeechCorrections = SpeechCorrections { it }
    }
}
