package com.awp.mobile.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Local SQLite database storing incompatible/complex workshop items so Stage 2
 * Workshop browsing can automatically hide them on-device without any external server.
 */
class BlacklistDb(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_NAME (
                workshop_id TEXT PRIMARY KEY,
                reason_code TEXT NOT NULL,
                title TEXT,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("CREATE TABLE IF NOT EXISTS $TABLE_NAME (workshop_id TEXT PRIMARY KEY, reason_code TEXT NOT NULL, title TEXT, created_at INTEGER NOT NULL)")
    }

    fun add(workshopId: String, reasonCode: String, title: String?) {
        val values = ContentValues().apply {
            put("workshop_id", workshopId)
            put("reason_code", reasonCode)
            put("title", title)
            put("created_at", System.currentTimeMillis())
        }
        writableDatabase.insertWithOnConflict(TABLE_NAME, null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun isBlocked(workshopId: String): Boolean {
        readableDatabase.rawQuery(
            "SELECT 1 FROM $TABLE_NAME WHERE workshop_id = ? LIMIT 1",
            arrayOf(workshopId)
        ).use { cursor ->
            return cursor.moveToFirst()
        }
    }

    fun count(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM $TABLE_NAME", null).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    fun allIds(): Set<String> {
        val out = HashSet<String>()
        readableDatabase.rawQuery("SELECT workshop_id FROM $TABLE_NAME", null).use { cursor ->
            while (cursor.moveToNext()) {
                out.add(cursor.getString(0))
            }
        }
        return out
    }

    fun clear() {
        writableDatabase.delete(TABLE_NAME, null, null)
    }

    companion object {
        private const val DB_NAME = "awp_local.db"
        private const val DB_VERSION = 1
        private const val TABLE_NAME = "blocked_workshop_items"
    }
}
