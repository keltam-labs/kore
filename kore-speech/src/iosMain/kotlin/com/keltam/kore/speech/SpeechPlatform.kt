package com.keltam.kore.speech

internal actual fun platformSpeechRecognizer(): SpeechRecognizer = UnavailableSpeechRecognizer

internal actual fun platformWakeWordUnavailableReason(): SpeechUnavailableReason =
    SpeechUnavailableReason.BackendNotConfigured
