package com.paras.scrollguard

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.time.LocalDate

data class SavedPost(val id: Long, val app: String, val text: String)
data class Recap(val secondsByVerdict: Map<Verdict, Int>, val skipped: Int) {
    val total: Int get() = secondsByVerdict.values.sum()
    fun seconds(vararg v: Verdict): Int = v.sumOf { secondsByVerdict[it] ?: 0 }
}

/** History keeps only a tag and a duration per post. Text is kept only for saved posts. */
class Store(context: Context) : SQLiteOpenHelper(context, "scrollguard.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE log(id INTEGER PRIMARY KEY, day TEXT, app TEXT, verdict TEXT, seconds INTEGER, skipped INTEGER)"
        )
        db.execSQL("CREATE TABLE saved(id INTEGER PRIMARY KEY, app TEXT, body TEXT UNIQUE)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    private fun today() = LocalDate.now().toString()

    fun log(app: String, verdict: Verdict, seconds: Int, skipped: Boolean): Long =
        writableDatabase.insert("log", null, ContentValues().apply {
            put("day", today())
            put("app", app)
            put("verdict", verdict.name)
            put("seconds", seconds)
            put("skipped", if (skipped) 1 else 0)
        })

    /** A failed quiz means those posts count as ordinary scrolling. */
    fun countAsScrolling(ids: List<Long>) {
        if (ids.isEmpty()) return
        writableDatabase.execSQL("UPDATE log SET verdict='NEUTRAL' WHERE id IN (${ids.joinToString(",")})")
    }

    /** The last [days] days, today included. */
    fun recap(days: Int = 1): Recap {
        val seconds = mutableMapOf<Verdict, Int>()
        var skipped = 0
        readableDatabase.rawQuery(
            "SELECT verdict, SUM(seconds), SUM(skipped) FROM log WHERE day>=? GROUP BY verdict", arrayOf(LocalDate.now().minusDays(days - 1L).toString())
        ).use { c ->
            while (c.moveToNext()) {
                val verdict = Verdict.entries.firstOrNull { it.name == c.getString(0) } ?: Verdict.NEUTRAL
                seconds[verdict] = c.getInt(1)
                skipped += c.getInt(2)
            }
        }
        return Recap(seconds, skipped)
    }

    fun save(app: String, text: String) {
        writableDatabase.insertWithOnConflict("saved", null, ContentValues().apply {
            put("app", app)
            put("body", text)
        }, SQLiteDatabase.CONFLICT_IGNORE)
    }

    fun saved(): List<SavedPost> {
        val out = mutableListOf<SavedPost>()
        readableDatabase.rawQuery("SELECT id, app, body FROM saved ORDER BY id DESC LIMIT 50", null).use { c ->
            while (c.moveToNext()) out += SavedPost(c.getLong(0), c.getString(1), c.getString(2))
        }
        return out
    }

    fun clear() {
        writableDatabase.delete("log", null, null)
        writableDatabase.delete("saved", null, null)
    }

    fun deleteSaved(id: Long) {
        writableDatabase.delete("saved", "id=?", arrayOf(id.toString()))
    }
}
