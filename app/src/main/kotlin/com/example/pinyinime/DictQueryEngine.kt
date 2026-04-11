package com.example.pinyinime

import android.content.Context

data class Candidate(val word: String, val freq: Int, val syllablesConsumed: Int = 1)

object DictQueryEngine {
    private const val MAX_BAR_CANDIDATES = 120
    private const val SINGLE_SYLLABLE_LIMIT = 400

    /**
     * Query single-character candidates for one pinyin syllable.
     * Used internally and for single-syllable lookups.
     */
    fun query(context: Context, pinyin: String): List<Candidate> {
        return querySingle(context, pinyin, SINGLE_SYLLABLE_LIMIT)
            .take(MAX_BAR_CANDIDATES)
    }

    fun queryAll(context: Context, syllables: List<String>): List<Candidate> {
        return queryAllInternal(context, syllables, MAX_BAR_CANDIDATES)
    }

    fun queryAllFull(context: Context, syllables: List<String>): List<Candidate> {
        return queryAllInternal(context, syllables, null)
    }

    private fun querySingle(context: Context, pinyin: String, limit: Int?): List<Candidate> {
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
            limit?.toString()
        )
        cursor.use {
            val wordCol = it.getColumnIndexOrThrow("word")
            val freqCol = it.getColumnIndexOrThrow("freq")
            while (it.moveToNext()) {
                results.add(Candidate(it.getString(wordCol), it.getInt(freqCol), syllablesConsumed = 1))
            }
        }

        return sortCandidates(results)
    }

    private fun queryAllInternal(context: Context, syllables: List<String>, maxCandidates: Int?): List<Candidate> {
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
                null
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
        for (c in querySingle(context, syllables.first(), SINGLE_SYLLABLE_LIMIT)) {
            if (seen.add(c.word)) combined.add(c)
        }

        val sorted = sortCandidates(combined)
        return if (maxCandidates == null) sorted else sorted.take(maxCandidates)
    }

    private fun sortCandidates(candidates: List<Candidate>): List<Candidate> {
        return candidates.sortedWith(
            compareBy<Candidate> { it.freq }
                .thenByDescending { it.syllablesConsumed }
                .thenByDescending { isCommonCjk(it.word) }
                .thenBy { it.word.length }
                .thenBy { it.word }
        )
    }

    private fun isCommonCjk(word: String): Boolean {
        if (word.isEmpty()) return false
        val cp = word.codePointAt(0)
        return cp in 0x4E00..0x9FFF
    }
}
