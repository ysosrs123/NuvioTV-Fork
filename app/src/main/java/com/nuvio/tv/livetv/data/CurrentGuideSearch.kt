package com.nuvio.tv.livetv.data

import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteException
import androidx.core.database.sqlite.transaction

/** Time-first equivalent of the broad guide search. Return null for a full-index retry.
 * No channel expansion or publication occurs until the complete ID set is available. */
internal object CurrentGuideSearch {
    private const val MAX_ROWS = 10_000
    private const val MAX_CHARS = 1_250_000

    // The replacement guide and the published guide alternate index names. Inspect only
    // the published table, so a staged import cannot select a plan for the wrong schema.
    internal fun coversStop(guide: SQLiteDatabase): Boolean {
        val name = guide.rawQuery("PRAGMA index_list(programs)", null).use { indexes ->
            while (indexes.moveToNext()) {
                val candidate = indexes.getString(1)
                if (candidate == "programs_start" || candidate == "next_programs_start") return@use candidate
            }
            return false
        }
        return guide.rawQuery("PRAGMA index_info($name)", null).use { columns ->
            columns.moveToNext() && columns.getString(2) == "start" &&
                columns.moveToNext() && columns.getString(2) == "stop"
        }
    }

    fun ids(guide: SQLiteDatabase, from: Long, until: Long, minStop: Long, queries: List<String>): List<Long>? {
        val args = arrayOf(from.toString(), until.toString(), minStop.toString())
        try {
            // Legacy guides would fetch 30 hours of programme records to check stop.
            // Intersect their two narrow indexes instead, until the next guide save.
            val window = if (coversStop(guide)) {
                "SELECT rowid FROM programs WHERE start>=? AND start<? AND stop>?"
            } else {
                "SELECT rowid FROM programs WHERE start>=? AND start<? INTERSECT " +
                    "SELECT rowid FROM programs WHERE stop>?"
            }
            val sql = "SELECT rowid,title,descr FROM programs WHERE rowid IN ($window LIMIT ${MAX_ROWS + 1})"
            guide.rawQuery(sql, args).use { rows ->
                if (rows.count > MAX_ROWS) return null
                if (rows.count == 0) return emptyList()
                SQLiteDatabase.create(null).use { local ->
                    // Keep the same tokenizer, phrase grammar and physical row IDs as program_search.
                    local.execSQL("CREATE VIRTUAL TABLE live USING fts4(title,descr,content='',tokenize=unicode61)")
                    local.transaction {
                        compileStatement("INSERT INTO live(docid,title,descr) VALUES (?,?,?)").use { insert ->
                            var remaining = MAX_CHARS
                            while (rows.moveToNext()) {
                                if (rows.position % 128 == 0) BackgroundWork.yieldToNavigation()
                                val title = rows.getString(1).orEmpty()
                                val description = rows.getString(2).orEmpty()
                                remaining -= title.length + description.length
                                if (remaining < 0) return null
                                insert.bindLong(1, rows.getLong(0))
                                insert.bindString(2, title)
                                insert.bindString(3, description)
                                insert.executeInsert()
                            }
                        }
                    }
                    val hits = queries.joinToString(" UNION ") { "SELECT docid FROM live WHERE live MATCH ?" }
                    return local.rawQuery("$hits ORDER BY 1", queries.toTypedArray()).use { matches ->
                        buildList { while (matches.moveToNext()) add(matches.getLong(0)) }
                    }
                }
            }
        } catch (_: SQLiteException) {
            // Some TV SQLite builds lack contentless FTS. The persistent index still works.
            return null
        }
    }
}
