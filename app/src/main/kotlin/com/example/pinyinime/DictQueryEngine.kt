package com.example.pinyinime

import android.content.Context

data class Candidate(val word: String, val freq: Int, val syllablesConsumed: Int = 1)

object DictQueryEngine {
    private const val MAX_CANDIDATES = 20

    /**
     * Query single-character candidates for one pinyin syllable.
     * Used internally and for single-syllable lookups.
     */
    fun query(context: Context, pinyin: String): List<Candidate> {
        if (pinyin.isBlank()) return emptyList()
        val db = DictDBHelper.getDB(context)
        val results = mutableListOf<Candidate>()

        val cursor = db.query(
            "dict",
            arrayOf("word", "freq"),
            "pinyin = ?",
            arrayOf(pinyin),
            null,
            null,
            "freq ASC, word ASC",
            "200"
        )
        cursor.use {
            val wordCol = it.getColumnIndexOrThrow("word")
            val freqCol = it.getColumnIndexOrThrow("freq")
            while (it.moveToNext()) {
                results.add(Candidate(it.getString(wordCol), it.getInt(freqCol), syllablesConsumed = 1))
            }
        }

        return results
            .sortedWith(
                compareBy<Candidate> { it.freq }
                    .thenByDescending { isCommonCjk(it.word) }
                    .thenBy { it.word.length }
                    .thenBy { it.word }
            )
            .take(MAX_CANDIDATES)
    }

    /**
     * Query candidates for an accumulated syllable sequence.
     * Returns multi-char word matches (longer first) followed by
     * single-char matches for the last syllable, deduplicated.
     */
    fun queryAll(context: Context, syllables: List<String>): List<Candidate> {
        if (syllables.isEmpty()) return emptyList()
        val db = DictDBHelper.getDB(context)
        val combined = mutableListOf<Candidate>()
        val seen = mutableSetOf<String>()

        // Multi-char candidates: longest match first
        for (len in minOf(syllables.size, 4) downTo 2) {
            val pinyin = syllables.take(len).joinToString(" ")
            val cursor = db.query(
                "dict",
                arrayOf("word", "freq"),
                "pinyin = ?",
                arrayOf(pinyin),
                null, null,
                "freq ASC, word ASC",
                "30"
            )
            cursor.use {
                val wordCol = it.getColumnIndexOrThrow("word")
                val freqCol = it.getColumnIndexOrThrow("freq")
                while (it.moveToNext()) {
                    val w = it.getString(wordCol)
                    if (seen.add(w)) {
                        combined.add(Candidate(w, it.getInt(freqCol), syllablesConsumed = len))
                    }
                }
            }
        }

        // Single-char candidates for the FIRST (oldest) syllable,
        // matching the remove-from-front behavior of appendToComposing(syllablesConsumed=1).
        for (c in query(context, syllables.first())) {
            if (seen.add(c.word)) combined.add(c)
        }

        return combined.take(MAX_CANDIDATES)
    }

    private fun isCommonCjk(word: String): Boolean {
        if (word.isEmpty()) return false
        val cp = word.codePointAt(0)
        return cp in 0x4E00..0x9FFF
    }
}
