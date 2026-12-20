package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechEvent
import kotlinx.coroutines.CancellationException

/**
 * Buffers PCM in windows of up to 30 seconds. Full windows become final and partial results include the entire
 * session transcript. Only windows with speech are transcribed. [append], [update] and [finish] share the serialized
 * session context.
 */
internal class LiveTranscription(
    private val windowSamples: Int = WhisperAudio.WINDOW_SAMPLES,
    private val pauseCutSamples: Int = WhisperAudio.PAUSE_CUT_SAMPLES,
) {
    /** Full windows awaiting transcription in capture order. */
    private val closed = ArrayDeque<Window>()

    /** Current window. */
    private var window = Window(capacity = windowSamples)

    /** Text from closed windows. */
    private val fixed = mutableListOf<String>()

    private var lastAudio: FloatArray? = null

    /** Current window text from the last pass. */
    private var current = ""

    /** Entire transcript so far. */
    val text: String
        get() = (fixed + current)
            .map(transform = String::trim)
            .filter(predicate = String::isNotEmpty)
            .joinToString(separator = " ")

    /** Adds [samples] to the current window. [hasVoice] indicates whether the microphone reader detected speech. */
    fun append(
        samples: FloatArray,
        hasVoice: Boolean,
    ) {
        if (!hasVoice && window.size >= pauseCutSamples) {
            close()
        }
        var offset = 0
        while (offset < samples.size) {
            offset += window.add(
                source = samples,
                offset = offset,
                voice = hasVoice,
            )
            if (window.isFull) {
                close()
            }
        }
    }

    /**
     * Finalizes full windows and transcribes the current window again if speech arrived since the last pass. Returns
     * the entire transcript or null if nothing changed.
     */
    suspend fun update(transcribe: suspend (FloatArray) -> String): String? = transcribePending(
        transcribe = transcribe,
        isFinal = false,
    )

    /** On stop, transcribes remaining audio including trailing silence and returns the final text. */
    suspend fun finish(transcribe: suspend (FloatArray) -> String): String = transcribePending(
        transcribe = transcribe,
        isFinal = true,
    ) ?: text

    /** Builds the result with PCM from the last transcribed window. */
    fun finalEvent(text: String): SpeechEvent.Final = SpeechEvent.Final(
        text = text,
        audio = lastAudio?.let { WhisperAudio.toSpeechAudio(windows = listOf(element = it)) },
    )

    private suspend fun transcribePending(
        transcribe: suspend (FloatArray) -> String,
        isFinal: Boolean,
    ): String? {
        val toFix = closed.size
        val snapshotWindow = window
        val audio = snapshotWindow.takeSnapshot(isFinal = isFinal)
        if (toFix == 0 && audio == null) {
            return null
        }
        try {
            repeat(times = toFix) {
                // Remove a window only after finalizing its text so failed passes stay pending.
                val closedWindow = closed.first()
                if (closedWindow.hasVoice) {
                    val samples = closedWindow.audio()
                    fixed += closedWindow.transcribe(
                        audio = samples,
                        infer = transcribe,
                    )
                    lastAudio = samples
                }
                closed.removeFirst()
                // Replace the provisional text of the first window with its full transcript.
                current = ""
            }
            if (audio != null) {
                current = snapshotWindow.transcribe(
                    audio = audio,
                    infer = transcribe,
                )
                lastAudio = audio
            }
        } catch (failed: Exception) {
            if (audio != null) {
                snapshotWindow.restoreSnapshot()
            }
            throw failed
        }
        return text
    }

    /** Closes the current window if it contains audio and starts another. */
    private fun close() {
        if (window.size == 0) {
            return
        }
        if (closed.size == MAX_PENDING_WINDOWS) {
            throw LiveTranscriptionFailure(
                message = "Whisper could not process $MAX_PENDING_WINDOWS pending audio windows in time",
            )
        }
        closed.addLast(element = window)
        window = Window(capacity = windowSamples)
    }

    /** Up to [capacity] audio samples with speech detection flags. */
    private class Window(
        capacity: Int,
    ) {
        private val samples = FloatArray(size = capacity)
        private var consecutiveFailures = 0

        suspend fun transcribe(
            audio: FloatArray,
            infer: suspend (FloatArray) -> String,
        ): String {
            try {
                return infer(audio).also { consecutiveFailures = 0 }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (++consecutiveFailures > MAX_WINDOW_RETRIES) {
                    throw LiveTranscriptionFailure(
                        message = "Whisper could not transcribe the same audio window" +
                            " after $MAX_WINDOW_RETRIES retries",
                        cause = error,
                    )
                }
                throw error
            }
        }

        var size = 0
            private set

        /** Whether this window has ever received speech. */
        var hasVoice = false
            private set

        /** Whether speech arrived since the last pass. */
        private var hasNewVoice = false

        /** Whether any audio arrived since the last pass. */
        private var hasNewAudio = false

        val isFull: Boolean
            get() = size == samples.size

        /** Copies as much of [source] from [offset] as fits and returns the sample count. */
        fun add(
            source: FloatArray,
            offset: Int,
            voice: Boolean,
        ): Int {
            val count = minOf(
                a = source.size - offset,
                b = samples.size - size,
            )
            if (count <= 0) {
                return 0
            }
            source.copyInto(
                destination = samples,
                destinationOffset = size,
                startIndex = offset,
                endIndex = offset + count,
            )
            size += count
            hasNewAudio = true
            if (voice) {
                hasVoice = true
                hasNewVoice = true
            }
            return count
        }

        fun audio(): FloatArray = samples.copyOf(newSize = size)

        /**
         * Returns audio for a pass or null if unnecessary. Live passes require new speech. The last pass ([isFinal])
         * requires new audio and some speech in the window.
         */
        fun takeSnapshot(isFinal: Boolean): FloatArray? {
            val needed = if (isFinal) hasNewAudio && hasVoice else hasNewVoice
            if (!needed) {
                return null
            }
            hasNewVoice = false
            hasNewAudio = false
            return audio()
        }

        /** The pass from [takeSnapshot] failed to finish. Queue its audio again. */
        fun restoreSnapshot() {
            hasNewVoice = true
            hasNewAudio = true
        }
    }
}

private const val MAX_PENDING_WINDOWS = 3
private const val MAX_WINDOW_RETRIES = 2

/** Continuing dictation would lose audio or retry inference indefinitely. */
internal class LiveTranscriptionFailure(
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** Initial listening time. Whisper requires at least one second of audio. */
internal const val FIRST_LIVE_UPDATE_MS = 1_000L

/** Minimum interval between passes to keep text responsive and avoid redundant work. */
internal const val MIN_LIVE_UPDATE_MS = 800L

/** Maximum interval between passes even after slow inference. */
internal const val MAX_LIVE_UPDATE_MS = 2_500L

/**
 * Wait as long as the previous pass took ([lastPassMs]) so draft inference uses at most half the available time. Fast
 * devices show text almost immediately and slower devices update in chunks.
 */
internal fun liveUpdateDelayMs(lastPassMs: Long): Long = lastPassMs.coerceIn(
    minimumValue = MIN_LIVE_UPDATE_MS,
    maximumValue = MAX_LIVE_UPDATE_MS,
)
