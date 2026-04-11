package com.example.pinyinime

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

object UserFrequencyStore {
    private const val DB_NAME = "ime_user_learning.db"
    private const val DB_VERSION = 1
    private const val TABLE = "user_freq"

    data class UserStat(
        val count: Int,
        val lastUsedAt: Long
    )

    private class Helper(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE (
                    pinyin TEXT NOT NULL,
                    word TEXT NOT NULL,
                    freq_count INTEGER NOT NULL DEFAULT 0,
                    last_used_at INTEGER NOT NULL DEFAULT 0,
                    PRIMARY KEY (pinyin, word)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_user_freq_pinyin ON $TABLE(pinyin)")
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // No migrations yet.
        }
    }

    fun makeKey(pinyin: String, word: String): String = "$pinyin\u0001$word"

    fun recordSelection(context: Context, pinyin: String, word: String) {
        if (pinyin.isBlank() || word.isBlank()) return
        val now = System.currentTimeMillis()
        val helper = Helper(context.applicationContext)
        helper.writableDatabase.use { db ->
            db.beginTransaction()
            try {
                var oldCount = 0
                db.rawQuery(
                    "SELECT freq_count FROM $TABLE WHERE pinyin = ? AND word = ?",
                    arrayOf(pinyin, word)
                ).use { c ->
                    if (c.moveToFirst()) {
                        oldCount = c.getInt(0)
                    }
                }
                val values = ContentValues().apply {
                    put("pinyin", pinyin)
                    put("word", word)
                    put("freq_count", oldCount + 1)
                    put("last_used_at", now)
                }
                if (oldCount > 0) {
                    db.update(TABLE, values, "pinyin = ? AND word = ?", arrayOf(pinyin, word))
                } else {
                    try {
                        db.insertOrThrow(TABLE, null, values)
                    } catch (_: SQLiteConstraintException) {
                        db.update(TABLE, values, "pinyin = ? AND word = ?", arrayOf(pinyin, word))
                    }
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }
    }

    fun loadStats(context: Context, pinyins: Collection<String>): Map<String, UserStat> {
        val normalized = pinyins.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        if (normalized.isEmpty()) return emptyMap()

        val helper = Helper(context.applicationContext)
        val placeholders = normalized.joinToString(",") { "?" }
        val sql = """
            SELECT pinyin, word, freq_count, last_used_at
            FROM $TABLE
            WHERE pinyin IN ($placeholders)
        """.trimIndent()

        val out = mutableMapOf<String, UserStat>()
        helper.readableDatabase.rawQuery(sql, normalized.toTypedArray()).use { c ->
            val pinyinCol = c.getColumnIndexOrThrow("pinyin")
            val wordCol = c.getColumnIndexOrThrow("word")
            val countCol = c.getColumnIndexOrThrow("freq_count")
            val timeCol = c.getColumnIndexOrThrow("last_used_at")
            while (c.moveToNext()) {
                val pinyin = c.getString(pinyinCol)
                val word = c.getString(wordCol)
                out[makeKey(pinyin, word)] = UserStat(
                    count = c.getInt(countCol),
                    lastUsedAt = c.getLong(timeCol)
                )
            }
        }
        return out
    }
}
