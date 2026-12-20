package com.keltam.kore.speech

/** Reason a session ends without a speech result. */
public sealed interface SpeechError {
    /** Microphone permission was denied or revoked. */
    public data object PermissionDenied : SpeechError

    /** The browser blocks access to the speech recognition service. */
    public data object ServiceNotAllowed : SpeechError

    /** The recognizer cannot start a session in this environment. */
    public data class Unavailable(
        val reason: SpeechUnavailableReason,
    ) : SpeechError

    /** The service requires a network connection. */
    public data object NoNetwork : SpeechError

    /** Another listening collection replaced this session. */
    public data object Replaced : SpeechError

    /** The session ended without recognizable speech. */
    public data object NoSpeech : SpeechError

    /** The session timed out waiting for the final result. */
    public data object FinalTimeout : SpeechError

    /** Capture yielded only digital silence. */
    public data object NoAudio : SpeechError

    /** The engine is busy or received too many requests. */
    public data object Busy : SpeechError

    /** The speech model failed to download or load. */
    public data object ModelDownloadFailed : SpeechError

    /** Recognizer failure with its original cause. */
    public data class Failed(
        val cause: Throwable,
    ) : SpeechError
}
