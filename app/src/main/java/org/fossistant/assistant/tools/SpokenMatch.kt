package org.fossistant.assistant.tools

import java.text.Normalizer
import java.util.Locale

/** Finds what the user means among things they saved ("eggs" -> "12 Eggs"). It rather finds nothing than something else. */
internal object SpokenMatch {
    private val WORD = Regex("[\\p{L}\\p{N}]+")
    private val MARKS = Regex("\\p{M}+")
    private val ENDINGS = setOf("s", "es", "ing", "ed")

    /** Lower-case words without accents, apart from [ignore]. */
    fun words(text: String, ignore: Set<String> = emptySet()): List<String> =
        WORD.findAll(plain(text)).map { it.value }.filterNot { it in ignore }.toList()

    private fun plain(text: String): String =
        MARKS.replace(Normalizer.normalize(text.lowercase(Locale.ROOT), Normalizer.Form.NFD), "").replace("'", "").replace("’", "")

    /** Equal but for an English ending: "egg" and "eggs", "call" and "calling". */
    fun sameWord(a: String, b: String): Boolean {
        if (a == b) return true
        val (short, long) = if (a.length < b.length) a to b else b to a
        if (short.length < 3) return false
        return (long.startsWith(short) && long.substring(short.length) in ENDINGS) ||
            (short.endsWith("y") && long == short.dropLast(1) + "ies")
    }

    private fun List<String>.has(word: String) = any { sameWord(it, word) }

    /**
     * Positions of the best matches for [query]: the ones that say the same, otherwise the ones that contain all its
     * words. Words in [ignore] don't count ("my shopping list" -> "shopping").
     */
    fun find(query: String, candidates: List<String>, ignore: Set<String> = emptySet()): List<Int> {
        val asked = words(query, ignore)
        if (asked.isEmpty()) return emptyList()
        val texts = candidates.map { words(it, ignore) }
        val same = texts.indices.filter { i -> texts[i].size == asked.size && texts[i].zip(asked).all { (a, b) -> sameWord(a, b) } }
        if (same.isNotEmpty()) return same
        val containing = texts.indices.filter { i -> asked.all { texts[i].has(it) } }
        if (containing.isNotEmpty() || !isWrittenWithoutSpaces(query)) return containing
        val part = asked.joinToString("")
        return texts.indices.filter { part in texts[it].joinToString("") }
    }

    /** Positions of the candidates whose words are all in [query]: "calling mom tomorrow" -> "Call Mom". */
    fun findInside(query: String, candidates: List<String>, ignore: Set<String> = emptySet()): List<Int> {
        val asked = words(query, ignore)
        return candidates.indices.filter { i ->
            val text = words(candidates[i], ignore)
            text.isNotEmpty() && text.all { asked.has(it) }
        }
    }

    private fun isWrittenWithoutSpaces(text: String): Boolean = text.any {
        Character.UnicodeScript.of(it.code) in setOf(
            Character.UnicodeScript.HAN, Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.THAI
        )
    }
}
