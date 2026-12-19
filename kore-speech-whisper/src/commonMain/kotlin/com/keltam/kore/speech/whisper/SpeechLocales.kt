package com.keltam.kore.speech.whisper

import com.keltam.kore.speech.requireLanguageTag

/** Idiomas base admitidos por Whisper. La región y la escritura se ignoran. */
internal object SpeechLocales {
    private val languages = (
        "en zh de es ru ko fr ja pt tr pl ca nl ar sv it id hi fi vi he uk el ms cs ro da " +
            "hu ta no th ur hr bg lt la mi ml cy sk te fa lv bn sr az sl kn et mk br eu is hy ne mn bs kk sq sw " +
            "gl mr pa si km sn yo so af oc ka be tg sd gu am yi lo uz fo ht ps tk nn mt sa lb my bo tl mg as tt " +
            "haw ln ha ba jw su yue"
    ).split(' ').toSet()

    fun whisperLanguage(tag: String): String? {
        try {
            requireLanguageTag(languageTag = tag)
        } catch (_: IllegalArgumentException) {
            return null
        }
        val language = tag.substringBefore(delimiter = '-').lowercase()
        return when (language) {
            "nb" -> "no"
            "iw" -> "he"
            "in" -> "id"
            "ji" -> "yi"
            "jv" -> "jw"
            "fil" -> "tl"
            else -> language.takeIf(predicate = languages::contains)
        }
    }
}
