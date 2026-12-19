package com.keltam.kore.speech

/** Motivo por el que una sesión termina sin un resultado de voz. */
public sealed interface SpeechError {
    /** La autorización necesaria para escuchar se denegó o se retiró. */
    public data object PermissionDenied : SpeechError

    /** El navegador no permite usar el servicio de reconocimiento de voz. */
    public data object ServiceNotAllowed : SpeechError

    /** El reconocedor no puede iniciar la sesión en este entorno. */
    public data class Unavailable(
        val reason: SpeechUnavailableReason,
    ) : SpeechError

    /** El servicio necesita conexión a la red. */
    public data object NoNetwork : SpeechError

    /** Otra colección de escucha reemplazó esta sesión. */
    public data object Replaced : SpeechError

    /** La sesión terminó sin voz reconocible. */
    public data object NoSpeech : SpeechError

    /** Venció la espera del resultado final de la sesión. */
    public data object FinalTimeout : SpeechError

    /** La captura solo entregó silencio digital. */
    public data object NoAudio : SpeechError

    /** El motor está ocupado o recibió demasiadas solicitudes. */
    public data object Busy : SpeechError

    /** Falló la descarga o carga del modelo de voz. */
    public data object ModelDownloadFailed : SpeechError

    /** Fallo del reconocedor con su causa original. */
    public data class Failed(
        val cause: Throwable,
    ) : SpeechError
}
