package com.gucodero.kore.speech

/** Motivo de indisponibilidad que la app puede presentar al usuario. */
public enum class SpeechUnavailableReason {
    /** El módulo base se usa sin un motor de reconocimiento. */
    BackendNotConfigured,

    /** La plataforma no puede ejecutar el reconocedor. */
    PlatformNotSupported,

    /** El navegador carece de una API de reconocimiento compatible. */
    BrowserNotSupported,

    /** Falta un servicio de reconocimiento o está desactivado. */
    NoRecognizer,

    /** El motor no admite el idioma solicitado. */
    LanguageNotSupported,

    /** No hay una entrada de audio disponible. */
    NoMicrophone,

    /** El navegador requiere un contexto seguro para acceder a la voz. */
    InsecureContext,
}
