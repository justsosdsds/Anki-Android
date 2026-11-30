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
import androidx.compose.foundation.basicMarquee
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults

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
import androidx.compose.ui.res.painterResource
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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.ichi2.anki.AnkiActivity
import com.ichi2.anki.R
import java.io.File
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
    private val booksByTopic = mutableStateOf<Map<Long, List<KnowledgeBookMeta>>>(emptyMap())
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
        val appBarColor =
            androidx.compose.ui.graphics.Color(
                themeColor(com.ichi2.anki.common.android.R.attr.appBarColor, scheme.surface.toArgb()),
            )
        val appBarTextColor =
            androidx.compose.ui.graphics.Color(
                themeColor(com.ichi2.anki.common.android.R.attr.actionBarTextColor, scheme.onSurface.toArgb()),
            )
        setContent {
            MaterialTheme(colorScheme = scheme) {
                LibraryScreen(appBarColor, appBarTextColor)
            }
        }
        installFloatingMenu()
    }

    private fun installFloatingMenu() {
        val content = findViewById<android.view.ViewGroup>(android.R.id.content)
        val overlay = layoutInflater.inflate(R.layout.include_floating_add_button, content, false)
        val binding = com.ichi2.anki.databinding.IncludeFloatingAddButtonBinding.bind(overlay)
        configureFloatingButtons(binding)
        FloatingAddMenuController(this, binding, setOf(R.id.add_stats_button, R.id.add_browser_button)) { view ->
            handleFloatingAction(view)
        }
        content.addView(
            overlay,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
        )
        ViewCompat.setOnApplyWindowInsetsListener(overlay) { view, insets ->
            view.updatePadding(bottom = insets.getInsets(WindowInsetsCompat.Type.systemBars()).bottom)
            insets
        }
        ViewCompat.requestApplyInsets(overlay)
    }

    private fun configureFloatingButtons(binding: com.ichi2.anki.databinding.IncludeFloatingAddButtonBinding) {
        binding.fabMain.setText("＋")
        binding.addStatsButton.visibility = android.view.View.GONE
        binding.addKnowledgeButton.setText("导入")
        binding.addKnowledgeButton.setIconResource(R.drawable.ic_file_download_white)
        binding.addDeckButton.setText("新建主题")
        binding.addDeckButton.setIconResource(R.drawable.ic_notes)
        binding.addFilteredDeckButton.setText("牌组")
        binding.addFilteredDeckButton.setIconResource(R.drawable.ic_list_black)
        binding.addSharedButton.setText("卡片浏览器")
        binding.addSharedButton.setIconResource(R.drawable.ic_flashcard_black)
        binding.addSettingsButton.setText("设置")
        binding.addSettingsButton.setIconResource(R.drawable.ic_settings_black)
        binding.addHelpButton.setText("帮助")
        binding.addHelpButton.setIconResource(R.drawable.ic_help_black)
    }

    private fun handleFloatingAction(view: android.view.View) {
        when (view.id) {
            R.id.add_knowledge_button -> openDocument.launch(arrayOf("*/*"))
            R.id.add_deck_button -> showNewTopicState.value = true
            R.id.add_filtered_deck_button ->
                startActivity(
                    Intent(this, com.ichi2.anki.DeckPicker::class.java).putExtra("skip_home_redirect", true),
                )
            R.id.add_shared_button -> startActivity(Intent(this, com.ichi2.anki.CardBrowser::class.java))
            R.id.add_settings_button ->
                startActivity(com.ichi2.anki.preferences.PreferencesActivity.getIntent(this))
            R.id.add_help_button ->
                com.ichi2.anki.dialogs.help.HelpDialog
                    .newHelpInstance()
                    .show(supportFragmentManager, "help")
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
        val books = mutableMapOf<Long, List<KnowledgeBookMeta>>()
        map[0L] = store.docs(0L)
        books[0L] = store.books(0L)
        topics.forEach {
            map[it.id] = store.docs(it.id)
            books[it.id] = store.books(it.id)
        }
        docsByTopic.value = map
        booksByTopic.value = books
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

    private fun openBook(id: Long) {
        startActivity(Intent(this, EpubReaderActivity::class.java).putExtra(EpubReaderActivity.EXTRA_BOOK_ID, id))
    }

    private fun importTo(uri: Uri, topicId: Long) {
        if (importing.value) return
        importing.value = true
        pendingImport.value = null
        lifecycleScope.launch {
            try {
                val imported = withContext(Dispatchers.IO) {
                    val mime = contentResolver.getType(uri)
                    val name = queryDisplayName(uri) ?: if (mime == "application/epub+zip") "document.epub" else "document.txt"
                    val format = name.substringAfterLast('.', "").lowercase()
                    if (format == "epub" || mime == "application/epub+zip") {
                        val directory = File(filesDir, "knowledge/books").apply { mkdirs() }
                        val target = File(directory, "book-${System.currentTimeMillis()}.epub")
                        requireNotNull(contentResolver.openInputStream(uri)) { "无法读取文件" }.use { input ->
                            target.outputStream().use { output -> input.copyTo(output) }
                        }
                        val id = store.addBook(topicId, name, target.absolutePath)
                        require(id > 0) { "无法保存书籍" }
                        true to id
                    } else {
                        require(format in setOf("txt", "md", "markdown", "html", "htm")) { "暂不支持此文件类型" }
                        val content = requireNotNull(contentResolver.openInputStream(uri)) { "无法读取文件" }.use {
                            KnowledgeEpubImporter.readText(it)
                        }
                        require(content.isNotBlank()) { "文档没有正文" }
                        false to store.addImportedParts(topicId, listOf(KnowledgeEpubImporter.Part(name, format, content)))
                    }
                }
                expanded.value = expanded.value + topicId
                reload()
                if (imported.first) openBook(imported.second) else openDoc(imported.second)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Toast.makeText(this@KnowledgeLibraryActivity, "导入失败：${error.message ?: "文件损坏或无法读取"}", Toast.LENGTH_LONG).show()
            } finally {
                importing.value = false
            }
        }
    }

    private fun deleteBook(book: KnowledgeBookMeta) {
        store.getBook(book.id)?.let { runCatching { File(it.path).delete() } }
        store.deleteBook(book.id)
        reload()
    }

    private fun queryDisplayName(uri: Uri): String? =
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun LibraryScreen(
        appBarColor: androidx.compose.ui.graphics.Color,
        appBarTextColor: androidx.compose.ui.graphics.Color,
    ) {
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
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets.safeDrawing,
            topBar = {
                TopAppBar(
                    colors =
                        TopAppBarDefaults.topAppBarColors(
                            containerColor = appBarColor,
                            titleContentColor = appBarTextColor,
                            navigationIconContentColor = appBarTextColor,
                            actionIconContentColor = appBarTextColor,
                        ),
                    title = { Text("增量阅读") },
                    navigationIcon = {
                        Icon(
                            painter = painterResource(R.drawable.ic_notes),
                            contentDescription = null,
                            tint = appBarTextColor,
                            modifier = Modifier.padding(start = 16.dp, end = 8.dp),
                        )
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
                    booksByTopic.value[0L].orEmpty().forEach { book ->
                        BookRow(book = book, depth = 0)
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
                            booksByTopic.value[topic.id].orEmpty().forEach { book ->
                                BookRow(book = book, depth = 1)
                            }
                        }
                    }
                }

                if (topics.isEmpty() && docs[0L].isNullOrEmpty() && booksByTopic.value[0L].isNullOrEmpty()) {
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
                    overflow = TextOverflow.Clip,
                    modifier = Modifier.basicMarquee(iterations = 1, initialDelayMillis = 1200, velocity = 25.dp),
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
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                        modifier = Modifier.basicMarquee(iterations = 1, initialDelayMillis = 1200, velocity = 25.dp),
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
    private fun BookRow(
        book: KnowledgeBookMeta,
        depth: Int,
    ) {
        var menuOpen by remember { mutableStateOf(false) }
        var renameOpen by remember { mutableStateOf(false) }
        val context = LocalContext.current

        LaunchedEffect(menuOpen) {
            if (menuOpen) {
                androidx.appcompat.app.AlertDialog.Builder(context)
                    .setTitle(book.name)
                    .setItems(arrayOf("重命名", "删除")) { _, which ->
                        menuOpen = false
                        if (which == 0) {
                            renameOpen = true
                        } else {
                            deleteBook(book)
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
                    .pointerInput(book.id) {
                        detectTapGestures(
                            onTap = { openBook(book.id) },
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
                    book.name,
                    maxLines = 1,
                    overflow = TextOverflow.Clip,
                    modifier = Modifier.basicMarquee(iterations = 1, initialDelayMillis = 1200, velocity = 25.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "EPUB · ${(book.fraction * 100).roundToInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        HorizontalDivider()

        if (renameOpen) {
            var name by remember { mutableStateOf(book.name) }
            AlertDialog(
                onDismissRequest = { renameOpen = false },
                title = { Text("重命名书籍") },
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
                            store.renameBook(book.id, name.trim().ifEmpty { book.name })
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

