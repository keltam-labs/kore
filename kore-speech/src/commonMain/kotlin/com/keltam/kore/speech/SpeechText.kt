package com.keltam.kore.speech

/**
 * Añade lo dictado al final del campo, respetando los espacios en blanco que ya escribió el usuario.
 */
internal fun String.withDictation(spoken: String): String {
    val dictated = spoken.trim()
    return when {
        dictated.isEmpty() -> this
        isEmpty() || last().isWhitespace() -> this + dictated
        else -> "$this $dictated"
    }
}

/** Une los tramos que entrega un reconocedor en un solo texto. */
internal fun joinSpeechParts(parts: List<String>): String =
    parts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(separator = " ")

/**
 * Lo ya oído ([carried]) seguido de lo que oyó la sesión siguiente ([next]), para una frase que un reconocedor cortó a la
 * mitad. Si [replaysOverlap] está activo, se quitan las coincidencias de al menos [MIN_OVERLAP_WORDS] palabras
 * o de todo [next]. En los demás motores se conservan las repeticiones.
 */
internal fun continueSpeech(
    carried: String,
    next: String,
    replaysOverlap: Boolean = false,
): String {
    val before = carried.trim()
    val after = next.trim()
    if (before.isEmpty()) {
        return after
    }
    if (after.isEmpty()) {
        return before
    }
    if (!replaysOverlap) {
        return "$before $after"
    }
    val beforeWords = before.split(regex = SpeechWhitespace)
    val afterWords = after.split(regex = SpeechWhitespace)
    val beforeKeys = beforeWords.map { it.comparisonKey() }
    val afterKeys = afterWords.map { it.comparisonKey() }
    val overlap = (
        minOf(
            a = beforeKeys.size,
            b = afterKeys.size,
        ) downTo 1
    ).firstOrNull { size ->
        (size >= MIN_OVERLAP_WORDS || size == afterKeys.size) &&
            beforeKeys.takeLast(n = size) == afterKeys.take(n = size)
    } ?: 0
    if (overlap == afterWords.size) {
        return before
    }
    // lo repetido queda como lo escribió la sesión nueva: su puntuación es la que sigue con el resto
    return joinSpeechParts(parts = listOf(beforeWords.dropLast(n = overlap).joinToString(separator = " "), after))
}

/** Una palabra para comparar: sin mayúsculas ni la puntuación que el reconocedor le haya pegado. */
private fun String.comparisonKey(): String = lowercase().trim { !it.isLetterOrDigit() }

internal fun String.wordCount(): Int = if (isBlank()) 0 else trim().split(regex = SpeechWhitespace).size

private val SpeechWhitespace = Regex(pattern = "\\s+")

private const val MIN_OVERLAP_WORDS = 2
