package com.keltam.kore.speech

import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/** Abre sesiones de reconocimiento de voz a petición de la app. */
public interface SpeechRecognizer {
    /** Última disponibilidad conocida del reconocedor. */
    public val availability: SpeechAvailability

    /** Consulta de nuevo la disponibilidad de la plataforma. */
    public suspend fun checkAvailability(): SpeechAvailability = availability

    /** Cambios de disponibilidad que la plataforma comunica espontáneamente. */
    public val availabilityChanges: Flow<SpeechAvailability> get() = emptyFlow()

    /** Si es verdadero, el [SpeechEvent.Final] de cada sesión cierra la frase del usuario. */
    public val endsWithUtterance: Boolean get() = false

    /** Frecuencia aproximada de los parciales. */
    public val partialCadence: SpeechPartialCadence get() = SpeechPartialCadence.Live

    /**
     * Indica si el motor vuelve a procesar al comienzo de cada sesión el audio final de la anterior.
     * Por defecto, cada sesión empieza con audio nuevo.
     */
    public val replaysOverlap: Boolean get() = false

    /**
     * Abre una sesión por colección con la etiqueta BCP 47 [languageTag].
     * Al reemplazar una sesión, la colección anterior termina con [SpeechEvent.Failure] de motivo [SpeechError.Replaced].
     * Cancelar la colección libera la captura.
     * Los parciales contienen todo el texto de la sesión. El final o fallo cierra el flujo.
     * El audio depende del motor. En Whisper el final lleva el PCM de la última ventana transcrita
     * (hasta 30 segundos) y los parciales llegan sin audio.
     * Si falta autorización para capturar audio, emite [SpeechError.PermissionDenied].
     */
    public fun listen(languageTag: String): Flow<SpeechEvent>

    /** Pide el resultado final de la sesión activa. Sin una sesión activa, no hace nada. */
    public fun stop(): Unit
}

/** Ritmo con que un reconocedor actualiza la transcripción parcial. */
public enum class SpeechPartialCadence {
    /** Actualizaciones frecuentes mientras se habla. */
    Live,

    /** Actualizaciones por tramos que pueden tardar varios segundos. */
    Chunked,
}

/** Plazo por defecto para recibir la confirmación de parada o el resultado final. */
internal val SpeechPartialCadence.defaultFinalTimeout: Duration
    get() = when (this) {
        SpeechPartialCadence.Live -> 5.seconds
        SpeechPartialCadence.Chunked -> 60.seconds
    }
