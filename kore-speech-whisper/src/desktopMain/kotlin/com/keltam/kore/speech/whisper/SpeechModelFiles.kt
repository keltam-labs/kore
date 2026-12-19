package com.keltam.kore.speech.whisper

import java.io.File

/** Directorio de caché de Whisper para el usuario del sistema. */
internal object SpeechModelFiles {
    fun defaultDirectory(): String {
        val home = File(System.getProperty("user.home"))
        val os = System.getProperty("os.name").lowercase()
        val root = when {
            os.contains(other = "mac") -> home.resolve(relative = "Library/Caches")
            os.contains(
                other = "windows",
            ) -> System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let(block = ::File)
                ?: home.resolve(relative = "AppData/Local")
            else -> System.getenv("XDG_CACHE_HOME")?.let(block = ::File)?.takeIf(predicate = File::isAbsolute)
                ?: home.resolve(relative = ".cache")
        }
        return root.resolve(relative = "kore-speech/whisper").path
    }
}
