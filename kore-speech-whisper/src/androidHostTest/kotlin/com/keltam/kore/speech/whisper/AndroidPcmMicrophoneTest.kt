package com.keltam.kore.speech.whisper

import android.media.AudioRecord
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame

class AndroidPcmMicrophoneTest {
    @Test
    fun givenDeadAudioRecord_whenReading_thenReturnsBufferedPcmBeforeEndAndReleases() = runTest {
        var reads = 0
        var releases = 0
        val stream = AndroidPcmStream(
            readPcm = { buffer, offset, _ ->
                if (reads++ == 0) {
                    buffer[offset] = 16
                    2
                } else {
                    AudioRecord.ERROR_DEAD_OBJECT
                }
            },
            stop = { error("El AudioRecord desconectado ya no se puede detener") },
            release = { releases++ },
        )
        val buffer = ByteArray(4)

        assertEquals(2, stream.read(buffer))
        assertEquals(16.toByte(), buffer[0])
        assertEquals(-1, stream.read(buffer))
        stream.close()
        assertEquals(1, releases)
    }

    @Test
    fun givenOtherReadErrors_whenReading_thenReportsBusy() = runTest {
        for (code in listOf(AudioRecord.ERROR_INVALID_OPERATION, AudioRecord.ERROR_BAD_VALUE, AudioRecord.ERROR)) {
            val stream = AndroidPcmStream({ _, _, _ -> code }, {}, {})
            assertFailsWith<MicrophoneBusyException> { stream.read(ByteArray(4)) }
        }
    }

    @Test
    fun givenAudioRecordConstructorFailure_whenOpening_thenClassifiesTheCause() {
        val invalid = IllegalArgumentException()
        val denied = SecurityException()

        assertSame(invalid, assertFailsWith<NoMicrophoneException> { createAndroidAudioRecord { throw invalid } }.cause)
        assertSame(
            denied,
            assertFailsWith<MicrophoneDeniedException> { createAndroidAudioRecord { throw denied } }.cause,
        )
    }
}
