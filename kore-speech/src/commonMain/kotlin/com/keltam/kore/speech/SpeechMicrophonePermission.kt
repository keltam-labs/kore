package com.keltam.kore.speech

/** Microphone permission that the app checks or requests on platforms that require it. */
public interface SpeechMicrophonePermission {
    /** Checks the current permission. */
    public suspend fun isGranted(): Boolean

    /** Requests permission in response to a user action and returns whether the user granted it. */
    public suspend fun request(): Boolean
}
