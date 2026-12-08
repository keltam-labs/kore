package com.gucodero.kore.speech

/** Autorización de micrófono que la app consulta o solicita en plataformas que lo requieren. */
public interface SpeechMicrophonePermission {
    /** Consulta la autorización actual. */
    public suspend fun isGranted(): Boolean

    /** Solicita autorización desde una acción del usuario y devuelve si se concedió. */
    public suspend fun request(): Boolean
}
