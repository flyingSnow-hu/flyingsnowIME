package com.example.pinyinime

import android.content.Context

data class Candidate(val word: String, val freq: Int)

object DictQueryEngine {
    private const val MAX_CANDIDATES = 20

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
                results.add(Candidate(it.getString(wordCol), it.getInt(freqCol)))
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

    private fun isCommonCjk(word: String): Boolean {
        if (word.isEmpty()) return false
        val cp = word.codePointAt(0)
        return cp in 0x4E00..0x9FFF
    }
}
