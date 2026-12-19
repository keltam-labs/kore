package com.keltam.kore.speech.whisper

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import com.keltam.kore.speech.SpeechMicrophonePermission
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Permiso de grabación de Android. Crea una instancia por Activity en su hilo principal,
 * durante `onCreate` y antes de que empiece el ciclo `STARTED`.
 */
public class AndroidMicrophonePermission(
    private val activity: ComponentActivity,
) : SpeechMicrophonePermission {
    private var pending: CompletableDeferred<Boolean>? = null
    private val launcher = activity.registerForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        pending?.complete(value = granted)
        pending = null
    }

    override suspend fun isGranted(): Boolean = hasMicrophonePermission(context = activity)

    override suspend fun request(): Boolean = withContext(context = Dispatchers.Main.immediate) {
        if (isGranted()) {
            return@withContext true
        }
        pending?.let { return@withContext it.await() }
        val result = CompletableDeferred<Boolean>()
        pending = result
        try {
            launcher.launch(input = Manifest.permission.RECORD_AUDIO)
        } catch (error: Exception) {
            pending = null
            result.completeExceptionally(exception = error)
        }
        result.await()
    }
}

internal fun hasMicrophonePermission(context: Context): Boolean =
    context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
