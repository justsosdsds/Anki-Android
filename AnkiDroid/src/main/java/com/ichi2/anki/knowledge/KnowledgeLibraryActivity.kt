// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.knowledge

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar

import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.ichi2.anki.AnkiActivity
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class KnowledgeLibraryActivity : AnkiActivity() {
    private val store by lazy { KnowledgeStore(this) }

    private val readingTasksState = mutableStateOf<List<ReadingTask>>(emptyList())
    private val showQueueState = mutableStateOf(false)
    private val topicsState = mutableStateOf<List<KnowledgeTopic>>(emptyList())
    private val unfiledState = mutableStateOf(0)
    private val docsByTopic = mutableStateOf<Map<Long, List<KnowledgeDocMeta>>>(emptyMap())
    private val expanded = mutableStateOf<Set<Long>>(emptySet())
    private val showNewTopicState = mutableStateOf(false)
    private val importing = mutableStateOf(false)
    private val pendingImport = mutableStateOf<Uri?>(null)
    private val moveDocState = mutableStateOf<KnowledgeDocMeta?>(null)

    private val openDocument =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) pendingImport.value = uri
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        reload()
        val scheme = libraryColorScheme()
        setContent {
            MaterialTheme(colorScheme = scheme) {
                LibraryScreen()
            }
        }
    }

    private fun libraryColorScheme() =
        (if (com.ichi2.themes.Themes.isNightTheme) darkColorScheme() else lightColorScheme()).let { base ->
            base.copy(
                primary = androidx.compose.ui.graphics.Color(themeColor(androidx.appcompat.R.attr.colorPrimary, base.primary.toArgb())),
                background = androidx.compose.ui.graphics.Color(themeColor(android.R.attr.colorBackground, base.background.toArgb())),
                surface = androidx.compose.ui.graphics.Color(themeColor(android.R.attr.colorBackground, base.surface.toArgb())),
            )
        }

    private fun themeColor(
        attr: Int,
        fallback: Int,
    ): Int {
        val value = android.util.TypedValue()
        if (!theme.resolveAttribute(attr, value, true)) return fallback
        return if (value.resourceId != 0) {
            androidx.core.content.ContextCompat.getColor(this, value.resourceId)
        } else {
            value.data
        }
    }

    override fun onResume() {
        super.onResume()
        reload()
    }

    private fun reload() {
        val topics = store.topics()
        topicsState.value = topics
        unfiledState.value = store.unfiledCount()
        val map = mutableMapOf<Long, List<KnowledgeDocMeta>>()
        map[0L] = store.docs(0L)
        topics.forEach { map[it.id] = store.docs(it.id) }
        docsByTopic.value = map
        readingTasksState.value = store.readingTasks()
    }

    private fun readingOptions(id: Long) {
        val task = store.readingTask(id) ?: return
        val today = LocalDate.now().toEpochDay()
        val actions = if (task.status == "active") {
            listOf(
                "近期再读" to ReadingAction.SOON,
                "延长间隔" to ReadingAction.LATER,
                "延期 7 天" to ReadingAction.POSTPONE,
                "完成" to ReadingAction.DONE,
                "归档" to ReadingAction.ARCHIVE,
                "跳过（不改日期）" to ReadingAction.SKIP,
            )
        } else {
            listOf("恢复阅读" to ReadingAction.REACTIVATE)
        }
        val labels = actions.map { it.first } + "设置优先级"
        androidx.appcompat.app.AlertDialog.Builder(this)
            .setTitle(task.title)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == actions.size) {
                    val priorities = (0..100 step 10).toList()
                    androidx.appcompat.app.AlertDialog.Builder(this)
                        .setTitle("优先级（0 最高）")
                        .setSingleChoiceItems(priorities.map { "P$it" }.toTypedArray(), priorities.indexOf(task.priority)) { dialog, index ->
                            store.setReadingPriority(id, priorities[index])
                            dialog.dismiss()
                            reload()
                        }
                        .setNegativeButton("取消", null)
                        .show()
                } else {
                    store.answerReading(id, actions[which].second, today)
                    reload()
                }
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun toggle(topicId: Long) {
        val current = expanded.value
        expanded.value = if (topicId in current) current - topicId else current + topicId
    }

    private fun openDoc(id: Long) {
        startActivity(Intent(this, KnowledgeActivity::class.java).putExtra(KnowledgeActivity.EXTRA_DOC_ID, id))
    }

    private fun importTo(uri: Uri, topicId: Long) {
        if (importing.value) return
        importing.value = true
        pendingImport.value = null
        lifecycleScope.launch {
            try {
                val id = withContext(Dispatchers.IO) {
                    val mime = contentResolver.getType(uri)
                    val name = queryDisplayName(uri) ?: if (mime == "application/epub+zip") "document.epub" else "document.txt"
                    val format = name.substringAfterLast('.', "").lowercase()
                    val parts = requireNotNull(contentResolver.openInputStream(uri)) { "无法读取文件" }.use { input ->
                        if (format == "epub" || mime == "application/epub+zip") {
                            KnowledgeEpubImporter.read(input, cacheDir, name)
                        } else {
                            require(format in setOf("txt", "md", "markdown", "html", "htm")) { "暂不支持此文件类型" }
                            val content = KnowledgeEpubImporter.readText(input)
                            require(content.isNotBlank()) { "文档没有正文" }
                            listOf(KnowledgeEpubImporter.Part(name, format, content))
                        }
                    }
                    store.addImportedParts(topicId, parts)
                }
                expanded.value = expanded.value + topicId
                reload()
                openDoc(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Toast.makeText(this@KnowledgeLibraryActivity, "导入失败：${error.message ?: "文件损坏或无法读取"}", Toast.LENGTH_LONG).show()
            } finally {
                importing.value = false
            }
        }
    }

    private fun queryDisplayName(uri: Uri): String? =
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun LibraryScreen() {
        val topics = topicsState.value
        val unfiled = unfiledState.value
        val docs = docsByTopic.value
        val expandedNow = expanded.value
        val showDialog = showNewTopicState.value
        val importUri = pendingImport.value
        val movingDoc = moveDocState.value
        val showQueue = showQueueState.value
        val today = LocalDate.now().toEpochDay()
        val queue = ReadingScheduler.queue(readingTasksState.value, today)

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    title = { Text("增量阅读") },
                    navigationIcon = {
                        TextButton(onClick = { finish() }) {
                            Text("返回")
                        }
                    },
                    actions = {
                        TextButton(onClick = { showQueueState.value = !showQueue }) {
                            Text(if (showQueue) "资料" else "今日")
                        }
                        TextButton(enabled = !importing.value, onClick = { openDocument.launch(arrayOf("*/*")) }) {
                            Text(if (importing.value) "导入中…" else "导入")
                        }
                        TextButton(onClick = { showNewTopicState.value = true }) {
                            Text("新建")
                        }
                    },
                )
            },
        ) { padding ->
            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(padding),
                contentPadding = PaddingValues(vertical = 4.dp),
            ) {
                if (showQueue) {
                    item {
                        Column(Modifier.padding(16.dp)) {
                            Text("今日阅读：${queue.ready.size} 项 · 超额 ${queue.overflow.size} 项")
                            Text("每日预算 20 项；P0–P30 不自动延期。")
                            if (queue.overflow.isNotEmpty()) {
                                TextButton(onClick = {
                                    androidx.appcompat.app.AlertDialog.Builder(this@KnowledgeLibraryActivity)
                                        .setTitle("延期超额任务？")
                                        .setMessage("按优先级延后低优先任务，P0–P30 保留。")
                                        .setPositiveButton("确认") { _, _ -> store.postponeOverflow(); reload() }
                                        .setNegativeButton("取消", null)
                                        .show()
                                }) { Text("分级延期") }
                            }
                            if (queue.ready.isEmpty()) Text("当前没有计划内到期任务。")
                        }
                    }
                    items(queue.ready, key = { it.id }) { task ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f).clickable { openDoc(task.id) }) {
                                Text(task.title)
                                Text("P${task.priority} · ${LocalDate.ofEpochDay(task.dueDay)} · ${task.interval.toInt()} 天")
                            }
                            TextButton(onClick = { readingOptions(task.id) }) { Text("安排") }
                        }
                        HorizontalDivider()
                    }
                } else {
                item {
                    docs[0L].orEmpty().forEach { doc ->
                        DocRow(doc = doc, depth = 0, onMove = { moveDocState.value = doc })
                    }
                }

                items(topics) { topic ->
                    Column {
                        TopicRow(
                            topicId = topic.id,
                            title = topic.title,
                            count = topic.docCount,
                            expanded = topic.id in expandedNow,
                            onToggle = { toggle(topic.id) },
                        )
                        if (topic.id in expandedNow) {
                            docs[topic.id].orEmpty().forEach { doc ->
                                DocRow(doc = doc, depth = 1, onMove = { moveDocState.value = doc })
                            }
                        }
                    }
                }

                if (topics.isEmpty() && docs[0L].isNullOrEmpty()) {
                    item { EmptyHint("点右上角「新建」，或直接导入文章") }
                }
                }
            }
        }

        if (showDialog) {
            var name by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { showNewTopicState.value = false },
                title = { Text("新建主题") },
                text = {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        label = { Text("主题名称") },
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            store.addTopic(name.trim().ifEmpty { "未命名主题" })
                            showNewTopicState.value = false
                            reload()
                        },
                    ) {
                        Text("创建")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showNewTopicState.value = false }) {
                        Text("取消")
                    }
                },
            )
        }

        if (importUri != null) {
            AlertDialog(
                onDismissRequest = { pendingImport.value = null },
                title = { Text("导入到哪个主题") },
                text = {
                    Column {
                        TextButton(onClick = { importTo(importUri, 0L) }) {
                            Text("主页")
                        }
                        topics.forEach { topic ->
                            TextButton(onClick = { importTo(importUri, topic.id) }) {
                                Text(topic.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { pendingImport.value = null }) {
                        Text("取消")
                    }
                },
            )
        }

        if (movingDoc != null) {
            AlertDialog(
                onDismissRequest = { moveDocState.value = null },
                title = { Text("移动到") },
                text = {
                    Column {
                        if (movingDoc.topicId != 0L) {
                            TextButton(
                                onClick = {
                                    store.moveDoc(movingDoc.id, 0L)
                                    moveDocState.value = null
                                    reload()
                                },
                            ) {
                                Text("主页")
                            }
                        }
                        topics.filter { it.id != movingDoc.topicId }.forEach { topic ->
                            TextButton(
                                onClick = {
                                    store.moveDoc(movingDoc.id, topic.id)
                                    moveDocState.value = null
                                    reload()
                                },
                            ) {
                                Text(topic.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = { moveDocState.value = null }) {
                        Text("取消")
                    }
                },
            )
        }
    }

    @Composable
    private fun TopicRow(
        topicId: Long,
        title: String,
        count: Int,
        expanded: Boolean,
        onToggle: () -> Unit,
    ) {
        var menuOpen by remember { mutableStateOf(false) }
        var renameOpen by remember { mutableStateOf(false) }
        val context = LocalContext.current

        LaunchedEffect(menuOpen) {
            if (menuOpen) {
                androidx.appcompat.app.AlertDialog.Builder(context)
                    .setTitle(title)
                    .setItems(arrayOf("重命名", "删除")) { _, which ->
                        menuOpen = false
                        if (which == 0) {
                            renameOpen = true
                        } else {
                            store.deleteTopic(topicId)
                            reload()
                        }
                    }
                    .setOnDismissListener { menuOpen = false }
                    .show()
            }
        }

        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .pointerInput(topicId) {
                        detectTapGestures(
                            onTap = { onToggle() },
                            onLongPress = { menuOpen = true },
                        )
                    },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = if (expanded) "▾" else "▸",
                modifier = Modifier.padding(start = 14.dp, end = 4.dp),
                fontSize = 14.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(modifier = Modifier.weight(1f).padding(vertical = 12.dp)) {
                Text(
                    title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    fontWeight = FontWeight.SemiBold,
                    style = MaterialTheme.typography.bodyLarge,
                )
                Text(
                    "$count 篇",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider()

        if (renameOpen) {
            var name by remember { mutableStateOf(title) }
            AlertDialog(
                onDismissRequest = { renameOpen = false },
                title = { Text("重命名主题") },
                text = {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        label = { Text("名称") },
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            store.renameTopic(topicId, name.trim().ifEmpty { title })
                            renameOpen = false
                            reload()
                        },
                    ) {
                        Text("确定")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { renameOpen = false }) {
                        Text("取消")
                    }
                },
            )
        }
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Composable
    private fun DocRow(
        doc: KnowledgeDocMeta,
        depth: Int,
        onMove: () -> Unit,
    ) {
        var menuOpen by remember { mutableStateOf(false) }
        var renameOpen by remember { mutableStateOf(false) }
        val context = LocalContext.current

        LaunchedEffect(menuOpen) {
            if (menuOpen) {
                androidx.appcompat.app.AlertDialog.Builder(context)
                    .setTitle(doc.name)
                    .setItems(arrayOf("重命名", "移动", "阅读安排", "删除")) { _, which ->
                        menuOpen = false
                        when (which) {
                            0 -> renameOpen = true
                            1 -> onMove()
                            2 -> readingOptions(doc.id)
                            else -> {
                                store.delete(doc.id)
                                reload()
                            }
                        }
                    }
                    .setOnDismissListener { menuOpen = false }
                    .show()
            }
        }

        Row(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .pointerInput(doc.id) {
                        detectTapGestures(
                            onTap = { openDoc(doc.id) },
                            onLongPress = { menuOpen = true },
                        )
                    },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier =
                    Modifier
                        .weight(1f)
                        .padding(start = (34 * depth).dp, top = 10.dp, bottom = 10.dp),
            ) {
                Text(
                    doc.name,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "${doc.format.uppercase()} · ${formatDate(doc.addedAt)}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider()

        if (renameOpen) {
            var name by remember { mutableStateOf(doc.name) }
            AlertDialog(
                onDismissRequest = { renameOpen = false },
                title = { Text("重命名文章") },
                text = {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        label = { Text("名称") },
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            store.renameDoc(doc.id, name.trim().ifEmpty { doc.name })
                            renameOpen = false
                            reload()
                        },
                    ) {
                        Text("确定")
                    }
                },
                dismissButton = {
                    TextButton(onClick = { renameOpen = false }) {
                        Text("取消")
                    }
                },
            )
        }
    }

    @Composable
    private fun EmptyHint(text: String) {
        Text(
            text,
            modifier = Modifier.fillMaxWidth().padding(32.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    private fun formatDate(ms: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.getDefault()).format(Date(ms))
}

