package com.example.pinyinime

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File

/**
 * Manages the pinyin_dict.db asset.
 * On first use, copies the database from assets to internal storage,
 * then opens a read-only SQLiteDatabase for querying.
 */
object DictDBHelper {
    private const val DB_NAME = "pinyin_dict.db"
    private const val DB_VERSION = 2  // bump this to force re-copy on update

    @Volatile private var db: SQLiteDatabase? = null

    fun getDB(context: Context): SQLiteDatabase {
        db?.let { return it }
        synchronized(this) {
            db?.let { return it }
            val dbFile = context.getDatabasePath(DB_NAME)
            if (!dbFile.exists() || needsUpdate(context, dbFile)) {
                copyFromAssets(context, dbFile)
            }
            db = SQLiteDatabase.openDatabase(
                dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY
            )
            return db!!
        }
    }

    private fun needsUpdate(context: Context, dbFile: File): Boolean {
        // Simple version check: store version in a sibling .ver file
        val verFile = File(dbFile.parent, "$DB_NAME.ver")
        if (!verFile.exists()) return true
        return verFile.readText().trim().toIntOrNull() != DB_VERSION
    }

    private fun copyFromAssets(context: Context, dest: File) {
        dest.parentFile?.mkdirs()
        context.assets.open(DB_NAME).use { input ->
            dest.outputStream().use { output -> input.copyTo(output) }
        }
        // Write version stamp
        File(dest.parent, "$DB_NAME.ver").writeText(DB_VERSION.toString())
    }
}
