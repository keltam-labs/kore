package com.keltam.kore.speech

/** Reason for unavailability that the app can show the user. */
public enum class SpeechUnavailableReason {
    /** The base module has no recognition engine configured. */
    BackendNotConfigured,

    /** The platform cannot run the recognizer. */
    PlatformNotSupported,

    /** The browser lacks a compatible recognition API. */
    BrowserNotSupported,

    /** A recognition service is missing or disabled. */
    NoRecognizer,

    /** The engine does not support the requested language. */
    LanguageNotSupported,

    /** No audio input is available. */
    NoMicrophone,

    /** The browser requires a secure context for speech access. */
    InsecureContext,
}
