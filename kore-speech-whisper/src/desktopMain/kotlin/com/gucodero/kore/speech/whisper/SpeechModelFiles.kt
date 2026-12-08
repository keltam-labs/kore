package com.gucodero.kore.speech.whisper

import java.io.File

/** Directorio de caché de Whisper para el usuario del sistema. */
internal object SpeechModelFiles {
    fun defaultDirectory(): String {
        val home = File(System.getProperty("user.home"))
        val os = System.getProperty("os.name").lowercase()
        val root = when {
            os.contains("mac") -> home.resolve("Library/Caches")
            os.contains("windows") -> System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let(::File)
                ?: home.resolve("AppData/Local")
            else -> System.getenv("XDG_CACHE_HOME")?.let(::File)?.takeIf(File::isAbsolute) ?: home.resolve(".cache")
        }
        return root.resolve("kore-speech/whisper").path
    }
}
