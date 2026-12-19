package com.keltam.kore.speech.whisper

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext

/**
 * El microfono con `AudioRecord`: `VOICE_RECOGNITION`, 16 kHz, mono y PCM de 16 bits. El permiso `RECORD_AUDIO` lo
 * pide la pantalla antes; si falta, [open] falla con [MicrophoneDeniedException]. `AudioRecord` bloquea: todo
 * corre en `Dispatchers.IO`.
 */
internal class AndroidPcmMicrophone(
    private val context: Context,
) : PcmMicrophone {
    override val lock: Mutex get() = microphoneLock

    override fun isAvailable(): Boolean = context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE)

    @SuppressLint("MissingPermission") // se revisa aqui mismo
    override suspend fun open(): PcmAudioStream = withContext(context = Dispatchers.IO) {
        if (!hasMicrophonePermission(context = context)) {
            throw MicrophoneDeniedException()
        }
        val minBuffer = AudioRecord.getMinBufferSize(WhisperAudio.SAMPLE_RATE, CHANNEL, ENCODING)
        if (minBuffer <= 0) {
            throw NoMicrophoneException()
        }
        val record = createAndroidAudioRecord {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                WhisperAudio.SAMPLE_RATE,
                CHANNEL,
                ENCODING,
                maxOf(
                    a = minBuffer,
                    b = PcmMicrophone.CHUNK_BYTES * 4,
                ),
            )
        }
        try {
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                throw MicrophoneBusyException()
            }
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                throw MicrophoneBusyException()
            }
            AndroidPcmStream(
                readPcm = { buffer, offset, size -> record.read(buffer, offset, size, AudioRecord.READ_NON_BLOCKING) },
                stop = record::stop,
                release = record::release,
            )
        } catch (error: Exception) {
            record.release()
            if (error is SecurityException) {
                throw MicrophoneDeniedException(cause = error)
            }
            throw error
        }
    }

    private companion object {
        val microphoneLock = Mutex()
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
    }
}

internal inline fun <T> createAndroidAudioRecord(create: () -> T): T = try {
    create()
} catch (error: IllegalArgumentException) {
    throw NoMicrophoneException(cause = error)
} catch (error: SecurityException) {
    throw MicrophoneDeniedException(cause = error)
}

internal class AndroidPcmStream(
    private val readPcm: (ByteArray, Int, Int) -> Int,
    private val stop: () -> Unit,
    private val release: () -> Unit,
) : PcmAudioStream {
    private var isClosed = false
    private var reachedEnd = false

    override suspend fun read(buffer: ByteArray): Int = withContext(context = Dispatchers.IO) {
        if (reachedEnd) {
            return@withContext -1
        }
        var filled = 0
        while (filled < buffer.size) {
            val read = readPcm(buffer, filled, buffer.size - filled)
            when {
                read == AudioRecord.ERROR_DEAD_OBJECT -> {
                    reachedEnd = true
                    return@withContext if (filled == 0) -1 else filled
                }
                read < 0 -> throw MicrophoneBusyException(
                    cause = IllegalStateException("AudioRecord.read devolvió $read"),
                )
                read == 0 -> delay(timeMillis = 10)
                else -> filled += read
            }
        }
        filled
    }

    override suspend fun close() {
        if (isClosed) {
            return
        }
        isClosed = true
        withContext(context = Dispatchers.IO) {
            try {
                if (!reachedEnd) {
                    stop()
                }
            } finally {
                release()
            }
        }
    }
}
