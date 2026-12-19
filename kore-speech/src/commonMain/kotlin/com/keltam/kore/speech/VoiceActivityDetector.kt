package com.keltam.kore.speech

import kotlin.math.max

/**
 * Estima el ruido de fondo y detecta voz cuando varios bloques consecutivos superan el umbral.
 */
public class VoiceActivityDetector(
    private val minLevel: Float = MIN_VOICE_LEVEL,
    private val ratio: Float = VOICE_RATIO,
    private val riseRate: Float = RISE_RATE,
    private val fallRate: Float = FALL_RATE,
    private val minRun: Int = MIN_RUN,
) {
    /** El ruido de fondo estimado hasta ahora, de 0 a 1; null antes del primer bloque. */
    public var noiseFloor: Float? = null
        private set

    /** Cuántos bloques seguidos pasaron el umbral hasta ahora. */
    private var run: Int = 0

    /** Cuántos bloques se midieron desde que empezó la calibración. */
    private var measured: Int = 0

    /** Si el bloque de nivel [level] (0 a 1) trae voz; de paso actualiza el ruido de fondo. */
    public fun isVoice(level: Float): Boolean {
        val value = level.coerceIn(
            minimumValue = 0f,
            maximumValue = 1f,
        )
        val floor = noiseFloor
        measured++
        if (floor == null) {
            noiseFloor = value
            run = 0
            return false
        }
        val loud = value >= max(
            a = minLevel,
            b = floor * ratio,
        )
        val rate = when {
            value < floor -> fallRate
            loud -> riseRate * VOICE_RISE_FACTOR
            measured <= CALIBRATION_BLOCKS -> CALIBRATION_RISE
            else -> riseRate
        }
        noiseFloor = floor + (value - floor) * rate
        run = if (loud) run + 1 else 0
        return run >= minRun
    }

    /** El micrófono se abrió de nuevo: el ruido de fondo se conserva y vuelve a ajustarse rápido, como al empezar. */
    public fun recalibrate(): Unit {
        measured = 0
        run = 0
    }

    public companion object {
        /**
         * El nivel mínimo de la voz: un RMS de 0,02 (~-34 dBFS) con la ganancia de 4 del nivel. Una voz normal frente al
         * micrófono da de 0,1 a 1; el ruido de un portátil en una oficina, menos de 0,05.
         */
        public const val MIN_VOICE_LEVEL: Float = 0.08f

        /** Cuántas veces el ruido de fondo tiene que sonar un bloque para contar como voz. */
        public const val VOICE_RATIO: Float = 2.5f

        /** Cuánto sube el ruido de fondo por bloque hacia un nivel más alto (con bloques de 100 ms, ~10 s). */
        public const val RISE_RATE: Float = 0.01f

        /** Cuánto baja el ruido de fondo por bloque hacia un nivel más bajo (en medio segundo casi todo). */
        public const val FALL_RATE: Float = 0.3f

        /** Cuántos bloques seguidos tienen que pasar el umbral para que sea voz (con bloques de 100 ms, 0,2 s). */
        public const val MIN_RUN: Int = 2

        /** Cuánto de [RISE_RATE] sube el ruido de fondo con un bloque que es voz. */
        public const val VOICE_RISE_FACTOR: Float = 0.2f

        /** Cuántos bloques dura la calibración (con bloques de 100 ms, medio segundo). */
        public const val CALIBRATION_BLOCKS: Int = 5

        /** Cuánto sube el ruido de fondo por bloque durante la calibración. */
        public const val CALIBRATION_RISE: Float = 0.2f
    }
}
