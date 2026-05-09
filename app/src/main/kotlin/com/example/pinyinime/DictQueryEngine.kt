package com.example.pinyinime

import android.content.Context

data class Candidate(
    val word: String,
    val freq: Int,
    val syllablesConsumed: Int = 1,
    val sourcePinyin: String = ""
)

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
        val seen = mutableSetOf<String>()
        val forms = expandPinyinForms(pinyin)

        val placeholders = forms.joinToString(",") { "?" }
        val sql = buildString {
            append("SELECT word, freq FROM dict WHERE pinyin IN (")
            append(placeholders)
            append(") ORDER BY freq ASC, word ASC")
            if (limit != null) {
                append(" LIMIT ")
                append(limit)
            }
        }
        val cursor = db.rawQuery(sql, forms.toTypedArray())
        cursor.use {
            val wordCol = it.getColumnIndexOrThrow("word")
            val freqCol = it.getColumnIndexOrThrow("freq")
            while (it.moveToNext()) {
                val word = it.getString(wordCol)
                if (!seen.add(word)) continue
                results.add(
                    Candidate(
                        word = word,
                        freq = it.getInt(freqCol),
                        syllablesConsumed = 1,
                        sourcePinyin = pinyin
                    )
                )
            }
        }

        val userStats = UserFrequencyStore.loadStats(context, forms)
        return sortCandidates(results, userStats)
    }

    private fun queryAllInternal(context: Context, syllables: List<String>, maxCandidates: Int?): List<Candidate> {
        if (syllables.isEmpty()) return emptyList()
        val db = DictDBHelper.getDB(context)
        val combined = mutableListOf<Candidate>()
        val seen = mutableSetOf<String>()

        // Multi-char candidates: longest match first
        val pinyinScopes = mutableSetOf<String>()
        for (len in minOf(syllables.size, 4) downTo 2) {
            val pinyin = syllables.take(len).joinToString(" ")
            val forms = expandPinyinForms(pinyin)
            pinyinScopes += forms
            val placeholders = forms.joinToString(",") { "?" }
            val cursor = db.rawQuery(
                "SELECT word, freq FROM dict WHERE pinyin IN ($placeholders) ORDER BY freq ASC, word ASC",
                forms.toTypedArray()
            )
            cursor.use {
                val wordCol = it.getColumnIndexOrThrow("word")
                val freqCol = it.getColumnIndexOrThrow("freq")
                while (it.moveToNext()) {
                    val w = it.getString(wordCol)
                    if (seen.add(w)) {
                        combined.add(
                            Candidate(
                                word = w,
                                freq = it.getInt(freqCol),
                                syllablesConsumed = len,
                                sourcePinyin = pinyin
                            )
                        )
                    }
                }
            }
        }

        // Single-char candidates for the FIRST (oldest) syllable,
        // matching the remove-from-front behavior of appendToComposing(syllablesConsumed=1).
        pinyinScopes += syllables.first()
        for (c in querySingle(context, syllables.first(), SINGLE_SYLLABLE_LIMIT)) {
            if (seen.add(c.word)) combined.add(c)
        }

        val userStats = UserFrequencyStore.loadStats(context, pinyinScopes)
        val sorted = sortCandidates(combined, userStats)
        return if (maxCandidates == null) sorted else sorted.take(maxCandidates)
    }

    private fun expandPinyinForms(pinyin: String): List<String> {
        val forms = linkedSetOf(pinyin)
        if (pinyin.contains('ü')) forms += pinyin.replace("ü", "v")
        return forms.toList()
    }

    private fun sortCandidates(
        candidates: List<Candidate>,
        userStats: Map<String, UserFrequencyStore.UserStat>
    ): List<Candidate> {
        fun stat(c: Candidate): UserFrequencyStore.UserStat? {
            if (c.sourcePinyin.isEmpty()) return null
            return userStats[UserFrequencyStore.makeKey(c.sourcePinyin, c.word)]
        }

        fun wordLength(word: String): Int {
            return word.codePointCount(0, word.length)
        }

        return candidates.sortedWith(
            compareByDescending<Candidate> { wordLength(it.word) }
                .thenByDescending { stat(it)?.count ?: 0 }
                .thenBy { it.freq }
                .thenByDescending { stat(it)?.lastUsedAt ?: 0L }
                .thenByDescending { it.syllablesConsumed }
                .thenByDescending { isCommonCjk(it.word) }
                .thenBy { it.word }
        )
    }

    private fun isCommonCjk(word: String): Boolean {
        if (word.isEmpty()) return false
        val cp = word.codePointAt(0)
        return cp in 0x4E00..0x9FFF
    }
}
