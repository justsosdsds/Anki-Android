// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.knowledge

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray
import java.time.LocalDate

data class KnowledgeTopic(
    val id: Long,
    val title: String,
    val docCount: Int,
)

data class KnowledgeDoc(
    val id: Long,
    val topicId: Long,
    val name: String,
    val format: String,
    val content: String,
    val scroll: Int,
    val addedAt: Long,
)

data class KnowledgeDocMeta(
    val id: Long,
    val topicId: Long,
    val name: String,
    val format: String,
    val addedAt: Long,
)

class KnowledgeStore(
    context: Context,
) : SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE topics (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                title TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE docs (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                topic_id INTEGER NOT NULL DEFAULT 0,
                name TEXT NOT NULL,
                format TEXT NOT NULL,
                content TEXT NOT NULL,
                scroll INTEGER NOT NULL DEFAULT 0,
                added_at INTEGER NOT NULL,
                highlights TEXT NOT NULL DEFAULT '[]',
                priority INTEGER NOT NULL DEFAULT 50,
                due_day INTEGER NOT NULL DEFAULT 0,
                interval_days REAL NOT NULL DEFAULT 1.0,
                a_factor REAL NOT NULL DEFAULT 2.0,
                seen_count INTEGER NOT NULL DEFAULT 0,
                extract_count INTEGER NOT NULL DEFAULT 0,
                postpone_count INTEGER NOT NULL DEFAULT 0,
                reading_status TEXT NOT NULL DEFAULT 'active',
                answered_day INTEGER
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(
        db: SQLiteDatabase,
        oldVersion: Int,
        newVersion: Int,
    ) {
        if (oldVersion < 2) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS topics (
                    id INTEGER PRIMARY KEY AUTOINCREMENT,
                    title TEXT NOT NULL,
                    created_at INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL("ALTER TABLE docs ADD COLUMN topic_id INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 3) {
            listOf(
                "priority INTEGER NOT NULL DEFAULT 50",
                "due_day INTEGER NOT NULL DEFAULT 0",
                "interval_days REAL NOT NULL DEFAULT 1.0",
                "a_factor REAL NOT NULL DEFAULT 2.0",
                "seen_count INTEGER NOT NULL DEFAULT 0",
                "extract_count INTEGER NOT NULL DEFAULT 0",
                "postpone_count INTEGER NOT NULL DEFAULT 0",
                "reading_status TEXT NOT NULL DEFAULT 'active'",
                "answered_day INTEGER",
            ).forEach { db.execSQL("ALTER TABLE docs ADD COLUMN $it") }
            db.execSQL("UPDATE docs SET due_day = ?", arrayOf<Any>(LocalDate.now().toEpochDay()))
        }
    }

    fun topics(): List<KnowledgeTopic> {
        val result = mutableListOf<KnowledgeTopic>()
        readableDatabase
            .rawQuery(
                """
                SELECT t.id, t.title,
                       (SELECT COUNT(*) FROM docs d WHERE d.topic_id = t.id) AS n
                FROM topics t
                ORDER BY t.created_at DESC
                """.trimIndent(),
                null,
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    result.add(KnowledgeTopic(cursor.getLong(0), cursor.getString(1), cursor.getInt(2)))
                }
            }
        return result
    }

    fun unfiledCount(): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM docs WHERE topic_id = 0", null).use { cursor ->
            return if (cursor.moveToFirst()) cursor.getInt(0) else 0
        }
    }

    fun addTopic(title: String): Long =
        writableDatabase.insert(
            "topics",
            null,
            ContentValues().apply {
                put("title", title)
                put("created_at", System.currentTimeMillis())
            },
        )

    fun topicTitle(id: Long): String {
        if (id == 0L) return "未分类"
        readableDatabase
            .query("topics", arrayOf("title"), "id = ?", arrayOf(id.toString()), null, null, null)
            .use { cursor ->
                if (cursor.moveToFirst()) return cursor.getString(0)
            }
        return "未分类"
    }

    fun deleteTopic(id: Long) {
        writableDatabase.execSQL("UPDATE docs SET topic_id = 0 WHERE topic_id = ?", arrayOf<Any>(id))
        writableDatabase.delete("topics", "id = ?", arrayOf(id.toString()))
    }

    fun renameTopic(
        id: Long,
        title: String,
    ) {
        writableDatabase.execSQL("UPDATE topics SET title = ? WHERE id = ?", arrayOf<Any>(title, id))
    }

    fun add(
        topicId: Long,
        name: String,
        format: String,
        content: String,
    ): Long =
        writableDatabase.insert(
            "docs",
            null,
            ContentValues().apply {
                put("topic_id", topicId)
                put("name", name)
                put("format", format)
                put("content", content)
                put("added_at", System.currentTimeMillis())
                put("due_day", LocalDate.now().toEpochDay())
            },
        )

    fun docs(topicId: Long): List<KnowledgeDocMeta> {
        val result = mutableListOf<KnowledgeDocMeta>()
        readableDatabase
            .query(
                "docs",
                arrayOf("id", "topic_id", "name", "format", "added_at"),
                "topic_id = ?",
                arrayOf(topicId.toString()),
                null,
                null,
                "added_at DESC, id DESC",
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    result.add(
                        KnowledgeDocMeta(
                            cursor.getLong(0),
                            cursor.getLong(1),
                            cursor.getString(2),
                            cursor.getString(3),
                            cursor.getLong(4),
                        ),
                    )
                }
            }
        return result
    }

    internal fun addImportedParts(topicId: Long, parts: List<KnowledgeEpubImporter.Part>): Long {
        require(parts.isNotEmpty())
        val db = writableDatabase
        db.beginTransaction()
        try {
            var firstId = -1L
            // Reverse insertion retains spine order in the descending library listing.
            for (part in parts.asReversed()) {
                firstId = add(topicId, part.name, part.format, part.content)
                check(firstId > 0) { "无法保存导入资料" }
            }
            db.setTransactionSuccessful()
            return firstId
        } finally {
            db.endTransaction()
        }
    }

    internal fun docFormat(id: Long): String? =
        readableDatabase.query("docs", arrayOf("format"), "id = ?", arrayOf(id.toString()), null, null, null)
            .use { if (it.moveToFirst()) it.getString(0) else null }

    fun get(id: Long): KnowledgeDoc? {
        readableDatabase
            .query(
                "docs",
                arrayOf("id", "topic_id", "name", "format", "content", "scroll", "added_at"),
                "id = ?",
                arrayOf(id.toString()),
                null,
                null,
                null,
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    return KnowledgeDoc(
                        cursor.getLong(0),
                        cursor.getLong(1),
                        cursor.getString(2),
                        cursor.getString(3),
                        cursor.getString(4),
                        cursor.getInt(5),
                        cursor.getLong(6),
                    )
                }
            }
        return null
    }

    fun updateScroll(
        id: Long,
        y: Int,
    ) {
        writableDatabase.execSQL("UPDATE docs SET scroll = ? WHERE id = ?", arrayOf<Any>(y, id))
    }

    fun highlights(id: Long): String {
        readableDatabase
            .query("docs", arrayOf("highlights"), "id = ?", arrayOf(id.toString()), null, null, null)
            .use { cursor ->
                if (cursor.moveToFirst()) return cursor.getString(0) ?: "[]"
            }
        return "[]"
    }

    fun addHighlight(
        id: Long,
        text: String,
    ) {
        val array = JSONArray(highlights(id)).put(text)
        writableDatabase.execSQL(
            "UPDATE docs SET highlights = ? WHERE id = ?",
            arrayOf<Any>(array.toString(), id),
        )
    }

    fun removeHighlight(
        id: Long,
        text: String,
    ) {
        val array = JSONArray(highlights(id))
        val remaining = JSONArray()
        for (i in 0 until array.length()) {
            val value = array.optString(i)
            if (value != text) remaining.put(value)
        }
        writableDatabase.execSQL(
            "UPDATE docs SET highlights = ? WHERE id = ?",
            arrayOf<Any>(remaining.toString(), id),
        )
    }

    fun delete(id: Long) {
        writableDatabase.delete("docs", "id = ?", arrayOf(id.toString()))
    }

    fun renameDoc(
        id: Long,
        name: String,
    ) {
        writableDatabase.execSQL("UPDATE docs SET name = ? WHERE id = ?", arrayOf<Any>(name, id))
    }

    fun updateContent(
        id: Long,
        content: String,
    ) {
        writableDatabase.execSQL("UPDATE docs SET content = ? WHERE id = ?", arrayOf<Any>(content, id))
    }

    fun moveDoc(
        id: Long,
        topicId: Long,
    ) {
        writableDatabase.execSQL("UPDATE docs SET topic_id = ? WHERE id = ?", arrayOf<Any>(topicId, id))
    }

    internal fun readingTasks(): List<ReadingTask> {
        val result = mutableListOf<ReadingTask>()
        readableDatabase.rawQuery(
            "SELECT id, name, priority, due_day, interval_days, a_factor, seen_count, extract_count, postpone_count, reading_status, answered_day FROM docs",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                result.add(
                    ReadingTask(
                        cursor.getLong(0), cursor.getString(1), cursor.getInt(2), cursor.getLong(3),
                        cursor.getDouble(4), cursor.getDouble(5), cursor.getInt(6), cursor.getInt(7),
                        cursor.getInt(8), cursor.getString(9),
                        if (cursor.isNull(10)) null else cursor.getLong(10),
                    ),
                )
            }
        }
        return result
    }

    internal fun readingTask(id: Long): ReadingTask? = readingTasks().firstOrNull { it.id == id }

    internal fun setReadingPriority(id: Long, priority: Int) {
        writableDatabase.execSQL("UPDATE docs SET priority = ? WHERE id = ?", arrayOf<Any>(priority.coerceIn(0, 100), id))
    }

    private fun saveReadingTask(db: SQLiteDatabase, task: ReadingTask) {
        db.update(
            "docs",
            ContentValues().apply {
                put("priority", task.priority)
                put("due_day", task.dueDay)
                put("interval_days", task.interval)
                put("a_factor", task.factor)
                put("seen_count", task.seen)
                put("extract_count", task.extracts)
                put("postpone_count", task.postpones)
                put("reading_status", task.status)
                if (task.answeredDay == null) putNull("answered_day") else put("answered_day", task.answeredDay)
            },
            "id = ?",
            arrayOf(task.id.toString()),
        )
    }

    internal fun answerReading(id: Long, action: ReadingAction, today: Long = LocalDate.now().toEpochDay()) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            readingTask(id)?.let { saveReadingTask(db, ReadingScheduler.answer(it, action, today)) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    /** Explicit user action only; opening a queue never changes due dates. */
    internal fun postponeOverflow(today: Long = LocalDate.now().toEpochDay()): Int {
        val db = writableDatabase
        db.beginTransaction()
        try {
            var count = 0
            ReadingScheduler.queue(readingTasks(), today).overflow.forEach { task ->
                val delay = ReadingScheduler.overflowDelay(task.priority) ?: return@forEach
                saveReadingTask(db, task.copy(dueDay = today + delay, postpones = task.postpones + 1))
                count++
            }
            db.setTransactionSuccessful()
            return count
        } finally {
            db.endTransaction()
        }
    }

    private companion object {
        const val DB_NAME = "knowledge_docs.db"
        const val DB_VERSION = 3
    }
}

