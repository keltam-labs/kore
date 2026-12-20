package com.keltam.kore.speech

import kotlin.math.max

/** Estimates background noise and detects speech when consecutive blocks exceed the threshold. */
public class VoiceActivityDetector(
    private val minLevel: Float = MIN_VOICE_LEVEL,
    private val ratio: Float = VOICE_RATIO,
    private val riseRate: Float = RISE_RATE,
    private val fallRate: Float = FALL_RATE,
    private val minRun: Int = MIN_RUN,
) {
    /** Estimated noise floor from 0 to 1, or null before the first block. */
    public var noiseFloor: Float? = null
        private set

    /** Consecutive blocks above the threshold so far. */
    private var run: Int = 0

    /** Blocks measured since calibration began. */
    private var measured: Int = 0

    /** Checks for speech at [level] (0 to 1) and updates the noise floor. */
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

    /** After reopening the microphone, keep the noise floor and resume fast calibration. */
    public fun recalibrate(): Unit {
        measured = 0
        run = 0
    }

    public companion object {
        /**
         * Minimum speech level at 4x gain, equivalent to 0.02 RMS (about -34 dBFS). Normal speech near the microphone
         * ranges from 0.1 to 1. Laptop noise in an office stays below 0.05.
         */
        public const val MIN_VOICE_LEVEL: Float = 0.08f

        /** Minimum multiple of the noise floor for a block to count as speech. */
        public const val VOICE_RATIO: Float = 2.5f

        /** Upward adjustment of the noise floor per block (about 10 seconds with 100 ms blocks). */
        public const val RISE_RATE: Float = 0.01f

        /** Downward adjustment per block (almost complete in half a second). */
        public const val FALL_RATE: Float = 0.3f

        /** Consecutive blocks required for speech (0.2 seconds with 100 ms blocks). */
        public const val MIN_RUN: Int = 2

        /** Fraction of [RISE_RATE] applied to speech blocks. */
        public const val VOICE_RISE_FACTOR: Float = 0.2f

        /** Calibration length in blocks (half a second with 100 ms blocks). */
        public const val CALIBRATION_BLOCKS: Int = 5

        /** Upward adjustment per block during calibration. */
        public const val CALIBRATION_RISE: Float = 0.2f
    }
}
