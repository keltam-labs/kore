package com.keltam.kore.speech

/** Appends dictation to the field, preserving whitespace the user typed. */
internal fun String.withDictation(spoken: String): String {
    val dictated = spoken.trim()
    return when {
        dictated.isEmpty() -> this
        isEmpty() || last().isWhitespace() -> this + dictated
        else -> "$this $dictated"
    }
}

/** Combines recognizer segments into a single transcript. */
internal fun joinSpeechParts(parts: List<String>): String =
    parts.map { it.trim() }.filter { it.isNotEmpty() }.joinToString(separator = " ")

/**
 * Joins [carried] with [next] when a recognizer splits an utterance across sessions. If [replaysOverlap] is enabled,
 * removes overlaps covering at least [MIN_OVERLAP_WORDS] words or all of [next]. Other engines preserve repetitions.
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
    // Keep the newer punctuation because it connects to the rest of the new transcript.
    return joinSpeechParts(parts = listOf(beforeWords.dropLast(n = overlap).joinToString(separator = " "), after))
}

/** Lowercase word without surrounding punctuation for comparison. */
private fun String.comparisonKey(): String = lowercase().trim { !it.isLetterOrDigit() }

internal fun String.wordCount(): Int = if (isBlank()) 0 else trim().split(regex = SpeechWhitespace).size

private val SpeechWhitespace = Regex(pattern = "\\s+")

private const val MIN_OVERLAP_WORDS = 2
