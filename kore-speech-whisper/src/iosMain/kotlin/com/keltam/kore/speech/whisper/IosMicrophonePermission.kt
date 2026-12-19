package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.SpeechMicrophonePermission
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.useContents
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import platform.AVFAudio.AVAudioApplication
import platform.AVFAudio.AVAudioApplicationRecordPermissionGranted
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionRecordPermissionGranted
import platform.Foundation.NSProcessInfo
import kotlin.coroutines.resume

/** Permiso de grabación de iOS. La app explica su uso con `NSMicrophoneUsageDescription`. */
@OptIn(ExperimentalForeignApi::class)
public object IosMicrophonePermission : SpeechMicrophonePermission {
    private val hasAudioApplication: Boolean
        get() = NSProcessInfo.processInfo.operatingSystemVersion.useContents { majorVersion >= 17 }

    override suspend fun isGranted(): Boolean = if (hasAudioApplication) {
        AVAudioApplication.sharedInstance.recordPermission == AVAudioApplicationRecordPermissionGranted
    } else {
        AVAudioSession.sharedInstance().recordPermission == AVAudioSessionRecordPermissionGranted
    }

    override suspend fun request(): Boolean = withContext(context = Dispatchers.Main.immediate) {
        suspendCancellableCoroutine { continuation ->
            val reply: (Boolean) -> Unit = { granted -> continuation.resume(value = granted) }
            if (hasAudioApplication) {
                AVAudioApplication.requestRecordPermissionWithCompletionHandler(response = reply)
            } else {
                AVAudioSession.sharedInstance().requestRecordPermission(response = reply)
            }
        }
    }
}
