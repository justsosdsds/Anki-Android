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

data class KnowledgeBook(
    val id: Long,
    val topicId: Long,
    val name: String,
    val path: String,
    val addedAt: Long,
    val cfi: String?,
    val fraction: Double,
)

data class KnowledgeBookMeta(
    val id: Long,
    val topicId: Long,
    val name: String,
    val addedAt: Long,
    val fraction: Double,
)

data class KnowledgeNode(
    val id: Long,
    val bookId: Long?,
    val docId: Long?,
    val parentId: Long?,
    val cfi: String?,
    val title: String,
    val body: String,
    val pending: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
)

data class NodeHistory(
    val id: Long,
    val nodeId: Long,
    val title: String,
    val createdAt: Long,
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
        createV4Tables(db)
    }

    private fun createV4Tables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS books (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                topic_id INTEGER NOT NULL DEFAULT 0,
                name TEXT NOT NULL,
                path TEXT NOT NULL,
                added_at INTEGER NOT NULL,
                cfi TEXT,
                fraction REAL NOT NULL DEFAULT 0
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS nodes (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                book_id INTEGER,
                doc_id INTEGER,
                parent_id INTEGER,
                cfi TEXT,
                title TEXT NOT NULL,
                body TEXT NOT NULL,
                pending INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS node_history (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                node_id INTEGER NOT NULL,
                title TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_nodes_parent ON nodes(parent_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_nodes_book ON nodes(book_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_nodes_doc ON nodes(doc_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_history_node ON node_history(node_id)")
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
        if (oldVersion < 4) {
            createV4Tables(db)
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

    fun addBook(
        topicId: Long,
        name: String,
        path: String,
    ): Long =
        writableDatabase.insert(
            "books",
            null,
            ContentValues().apply {
                put("topic_id", topicId)
                put("name", name)
                put("path", path)
                put("added_at", System.currentTimeMillis())
            },
        )

    fun books(topicId: Long): List<KnowledgeBookMeta> {
        val result = mutableListOf<KnowledgeBookMeta>()
        readableDatabase
            .query(
                "books",
                arrayOf("id", "topic_id", "name", "added_at", "fraction"),
                "topic_id = ?",
                arrayOf(topicId.toString()),
                null,
                null,
                "added_at DESC, id DESC",
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    result.add(
                        KnowledgeBookMeta(
                            cursor.getLong(0),
                            cursor.getLong(1),
                            cursor.getString(2),
                            cursor.getLong(3),
                            cursor.getDouble(4),
                        ),
                    )
                }
            }
        return result
    }

    fun getBook(id: Long): KnowledgeBook? {
        readableDatabase
            .query(
                "books",
                arrayOf("id", "topic_id", "name", "path", "added_at", "cfi", "fraction"),
                "id = ?",
                arrayOf(id.toString()),
                null,
                null,
                null,
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    return KnowledgeBook(
                        cursor.getLong(0),
                        cursor.getLong(1),
                        cursor.getString(2),
                        cursor.getString(3),
                        cursor.getLong(4),
                        if (cursor.isNull(5)) null else cursor.getString(5),
                        cursor.getDouble(6),
                    )
                }
            }
        return null
    }

    fun updateBookProgress(
        id: Long,
        cfi: String?,
        fraction: Double,
    ) {
        writableDatabase.execSQL(
            "UPDATE books SET cfi = ?, fraction = ? WHERE id = ?",
            arrayOf<Any?>(cfi, fraction, id),
        )
    }

    fun moveBook(
        id: Long,
        topicId: Long,
    ) {
        writableDatabase.execSQL("UPDATE books SET topic_id = ? WHERE id = ?", arrayOf<Any>(topicId, id))
    }

    fun deleteBook(id: Long) {
        writableDatabase.delete("books", "id = ?", arrayOf(id.toString()))
    }

    fun renameBook(
        id: Long,
        name: String,
    ) {
        writableDatabase.execSQL("UPDATE books SET name = ? WHERE id = ?", arrayOf<Any>(name, id))
    }

    fun bookCount(topicId: Long): Int {
        readableDatabase.rawQuery("SELECT COUNT(*) FROM books WHERE topic_id = ?", arrayOf(topicId.toString())).use {
            return if (it.moveToFirst()) it.getInt(0) else 0
        }
    }

    fun addNode(
        bookId: Long?,
        docId: Long?,
        parentId: Long?,
        cfi: String?,
        title: String,
        body: String,
        pending: Boolean,
    ): Long {
        val now = System.currentTimeMillis()
        val id =
            writableDatabase.insert(
                "nodes",
                null,
                ContentValues().apply {
                    if (bookId == null) putNull("book_id") else put("book_id", bookId)
                    if (docId == null) putNull("doc_id") else put("doc_id", docId)
                    if (parentId == null) putNull("parent_id") else put("parent_id", parentId)
                    if (cfi == null) putNull("cfi") else put("cfi", cfi)
                    put("title", title)
                    put("body", body)
                    put("pending", if (pending) 1 else 0)
                    put("created_at", now)
                    put("updated_at", now)
                },
            )
        if (id > 0) {
            writableDatabase.insert(
                "node_history",
                null,
                ContentValues().apply {
                    put("node_id", id)
                    put("title", title)
                    put("created_at", now)
                },
            )
        }
        return id
    }

    private fun nodeFrom(cursor: android.database.Cursor): KnowledgeNode =
        KnowledgeNode(
            cursor.getLong(0),
            if (cursor.isNull(1)) null else cursor.getLong(1),
            if (cursor.isNull(2)) null else cursor.getLong(2),
            if (cursor.isNull(3)) null else cursor.getLong(3),
            if (cursor.isNull(4)) null else cursor.getString(4),
            cursor.getString(5),
            cursor.getString(6),
            cursor.getInt(7) != 0,
            cursor.getLong(8),
            cursor.getLong(9),
        )

    fun nodesFor(
        bookId: Long?,
        docId: Long?,
    ): List<KnowledgeNode> {
        val result = mutableListOf<KnowledgeNode>()
        val where: String
        val args: Array<String>
        if (bookId != null) {
            where = "book_id = ?"
            args = arrayOf(bookId.toString())
        } else {
            where = "doc_id = ?"
            args = arrayOf((docId ?: -1L).toString())
        }
        readableDatabase
            .query(
                "nodes",
                arrayOf("id", "book_id", "doc_id", "parent_id", "cfi", "title", "body", "pending", "created_at", "updated_at"),
                where,
                args,
                null,
                null,
                "created_at ASC, id ASC",
            ).use { cursor ->
                while (cursor.moveToNext()) result.add(nodeFrom(cursor))
            }
        return result
    }

    fun node(id: Long): KnowledgeNode? {
        readableDatabase
            .query(
                "nodes",
                arrayOf("id", "book_id", "doc_id", "parent_id", "cfi", "title", "body", "pending", "created_at", "updated_at"),
                "id = ?",
                arrayOf(id.toString()),
                null,
                null,
                null,
            ).use { if (it.moveToFirst()) return nodeFrom(it) }
        return null
    }

    fun updateNodeUnderstanding(
        id: Long,
        title: String,
    ) {
        val now = System.currentTimeMillis()
        writableDatabase.update("nodes", ContentValues().apply { put("title", title); put("updated_at", now) }, "id = ?", arrayOf(id.toString()))
        writableDatabase.insert(
            "node_history",
            null,
            ContentValues().apply {
                put("node_id", id)
                put("title", title)
                put("created_at", now)
            },
        )
    }

    fun nodeHistory(id: Long): List<NodeHistory> {
        val result = mutableListOf<NodeHistory>()
        readableDatabase
            .query("node_history", arrayOf("id", "node_id", "title", "created_at"), "node_id = ?", arrayOf(id.toString()), null, null, "created_at ASC, id ASC")
            .use { cursor ->
                while (cursor.moveToNext()) {
                    result.add(NodeHistory(cursor.getLong(0), cursor.getLong(1), cursor.getString(2), cursor.getLong(3)))
                }
            }
        return result
    }

    fun deleteNode(id: Long) {
        writableDatabase.delete("node_history", "node_id = ?", arrayOf(id.toString()))
        writableDatabase.delete("nodes", "parent_id = ?", arrayOf(id.toString()))
        writableDatabase.delete("nodes", "id = ?", arrayOf(id.toString()))
    }

    private companion object {
        const val DB_NAME = "knowledge_docs.db"
        const val DB_VERSION = 4
    }
}

