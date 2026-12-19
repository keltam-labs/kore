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
            stop = { error(message = "El AudioRecord desconectado ya no se puede detener") },
            release = { releases++ },
        )
        val buffer = ByteArray(size = 4)

        assertEquals(
            expected = 2,
            actual = stream.read(buffer = buffer),
        )
        assertEquals(
            expected = 16.toByte(),
            actual = buffer[0],
        )
        assertEquals(
            expected = -1,
            actual = stream.read(buffer = buffer),
        )
        stream.close()
        assertEquals(
            expected = 1,
            actual = releases,
        )
    }

    @Test
    fun givenOtherReadErrors_whenReading_thenReportsBusy() = runTest {
        for (code in listOf(AudioRecord.ERROR_INVALID_OPERATION, AudioRecord.ERROR_BAD_VALUE, AudioRecord.ERROR)) {
            val stream = AndroidPcmStream(
                readPcm = { _, _, _ -> code },
                stop = {},
                release = {},
            )
            assertFailsWith<MicrophoneBusyException> { stream.read(buffer = ByteArray(size = 4)) }
        }
    }

    @Test
    fun givenAudioRecordConstructorFailure_whenOpening_thenClassifiesTheCause() {
        val invalid = IllegalArgumentException()
        val denied = SecurityException()

        assertSame(
            expected = invalid,
            actual = assertFailsWith<NoMicrophoneException> { createAndroidAudioRecord { throw invalid } }.cause,
        )
        assertSame(
            expected = denied,
            actual = assertFailsWith<MicrophoneDeniedException> { createAndroidAudioRecord { throw denied } }.cause,
        )
    }
}
