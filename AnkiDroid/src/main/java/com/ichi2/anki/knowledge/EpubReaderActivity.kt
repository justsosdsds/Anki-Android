// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.knowledge

import android.annotation.SuppressLint
import android.content.Context
import android.os.Bundle
import android.view.ActionMode
import android.view.Menu
import android.view.MenuInflater
import android.view.View
import android.view.Window
import android.webkit.ConsoleMessage
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import androidx.webkit.WebViewAssetLoader
import androidx.webkit.WebViewClientCompat
import com.ichi2.anki.AnkiActivity
import com.ichi2.anki.R
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.File
import java.io.FileInputStream
import java.net.URLEncoder

/**
 * EPUB reader backed by foliate-js, served offline through WebViewAssetLoader.
 * Book bytes stay in app-private storage; only CFI/text notes are stored in SQLite.
 */
class EpubReaderActivity : AnkiActivity() {
    private val store by lazy { KnowledgeStore(this) }
    private val prefs by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }

    private lateinit var webView: WebView
    private lateinit var toolbar: androidx.appcompat.widget.Toolbar
    private lateinit var titleView: TextView

    private var bookId = -1L
    private var book: KnowledgeBook? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_epub_reader)

        bookId = intent.getLongExtra(EXTRA_BOOK_ID, -1L)
        book = if (bookId > 0) store.getBook(bookId) else null
        if (book == null) {
            Toast.makeText(this, "书籍不存在", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        toolbar = findViewById(R.id.epub_toolbar)
        titleView = findViewById(R.id.epub_title)
        titleView.text = book!!.name
        titleView.isSelected = true
        toolbar.setNavigationOnClickListener { finish() }
        toolbar.inflateMenu(R.menu.epub_reader_actions)
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_epub_toc -> {
                    showToc()
                    true
                }
                R.id.action_epub_nodes -> {
                    showNodeList()
                    true
                }
                R.id.action_epub_extract -> {
                    extractSelection()
                    true
                }
                R.id.action_epub_flow -> {
                    showFlowDialog()
                    true
                }
                R.id.action_epub_font -> {
                    showFontDialog()
                    true
                }
                else -> false
            }
        }

        webView = findViewById(R.id.epub_webview)
        applyWindowInsets()
        configureWebView()
        suppressSystemSelectionMenu()
        loadBook()
    }

    override fun onResume() {
        super.onResume()
        suppressSystemSelectionMenu()
    }

    private fun suppressSystemSelectionMenu() {
        val original = window.callback
        window.callback =
            object : Window.Callback by original {
                override fun onWindowStartingActionMode(callback: ActionMode.Callback?): ActionMode =
                    EmptyActionMode(this@EpubReaderActivity)

                override fun onWindowStartingActionMode(
                    callback: ActionMode.Callback?,
                    type: Int,
                ): ActionMode = EmptyActionMode(this@EpubReaderActivity)
            }
    }

    private class EmptyActionMode(
        context: Context,
    ) : ActionMode() {
        private val menu: Menu = PopupMenu(context, null).menu
        private val inflater = MenuInflater(context)

        override fun finish() = Unit

        override fun getMenu(): Menu = menu

        override fun getMenuInflater(): MenuInflater = inflater

        override fun getSubtitle(): CharSequence? = null

        override fun getTitle(): CharSequence? = null

        override fun getCustomView(): View? = null

        override fun invalidate() = Unit

        override fun setTitle(title: CharSequence?) = Unit

        override fun setTitle(resId: Int) = Unit

        override fun setSubtitle(subtitle: CharSequence?) = Unit

        override fun setSubtitle(resId: Int) = Unit

        override fun setCustomView(view: View?) = Unit
    }

    private fun applyWindowInsets() {
        val root = findViewById<View>(R.id.epub_root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            toolbar.updatePadding(top = bars.top)
            webView.updatePadding(bottom = bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = false
            allowContentAccess = false
        }
        webView.addJavascriptInterface(Bridge(), "KOS")
        webView.setBackgroundColor(if (com.ichi2.themes.Themes.isNightTheme) 0xFF0D1117.toInt() else 0xFFFFFFFF.toInt())
        val loader =
            WebViewAssetLoader.Builder()
                .addPathHandler(
                    "/assets/",
                    object : WebViewAssetLoader.PathHandler {
                        override fun handle(path: String): WebResourceResponse? {
                            val clean = path.trimStart('/')
                            val mime =
                                when (clean.substringAfterLast('.', "").lowercase()) {
                                    "html" -> "text/html"
                                    "js" -> "text/javascript"
                                    "css" -> "text/css"
                                    "json" -> "application/json"
                                    "svg" -> "image/svg+xml"
                                    "txt" -> "text/plain"
                                    else -> "application/octet-stream"
                                }
                            return runCatching {
                                WebResourceResponse(mime, "UTF-8", assets.open(clean))
                            }.getOrNull()
                        }
                    },
                )
                .addPathHandler(
                    "/books/",
                    object : WebViewAssetLoader.PathHandler {
                        override fun handle(path: String): WebResourceResponse? {
                            val file = File(File(filesDir, "knowledge/books"), path.substringAfterLast('/'))
                            if (!file.isFile) return null
                            return WebResourceResponse("application/epub+zip", null, FileInputStream(file))
                        }
                    },
                )
                .build()
        webView.webChromeClient =
            object : WebChromeClient() {
                override fun onConsoleMessage(msg: ConsoleMessage): Boolean {
                    android.util.Log.i("KOSWeb", "${msg.messageLevel()} ${msg.message()} @${msg.sourceId()}:${msg.lineNumber()}")
                    return true
                }
            }
        webView.webViewClient =
            object : WebViewClientCompat() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse? = loader.shouldInterceptRequest(request.url)

                override fun onPageFinished(
                    view: WebView,
                    url: String,
                ) {
                    webView.evaluateJavascript(
                        "window.kosSetNight && window.kosSetNight(${com.ichi2.themes.Themes.isNightTheme});",
                        null,
                    )
                    webView.evaluateJavascript(
                        "window.kosSetFont && window.kosSetFont(${prefs.getInt(KEY_FONT, 100)});",
                        null,
                    )
                    webView.evaluateJavascript(
                        "window.kosSetFlow && window.kosSetFlow(${JSONObject.quote(prefs.getString(KEY_FLOW, "paginated") ?: "paginated")});",
                        null,
                    )
                }
            }
    }

    private fun loadBook() {
        val current = book ?: return
        val fileName = File(current.path).name
        val encodedBook = encodeQuery("/books/$fileName")
        val encodedCfi = encodeQuery(current.cfi ?: "")
        val flow = encodeQuery(prefs.getString(KEY_FLOW, "paginated") ?: "paginated")
        val url =
            "https://appassets.androidplatform.net/assets/foliate/app.html" +
                "?book=$encodedBook&cfi=$encodedCfi&flow=$flow"
        webView.loadUrl(url)
    }

    private fun encodeQuery(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    private fun showNodeList() {
        val nodes = store.nodesFor(bookId, null)
        if (nodes.isEmpty()) {
            Toast.makeText(this, "还没有摘录", Toast.LENGTH_SHORT).show()
            return
        }
        val byParent = nodes.groupBy { it.parentId ?: -1L }
        val labels = mutableListOf<String>()
        val ordered = mutableListOf<KnowledgeNode>()

        fun walk(parent: Long, depth: Int) {
            byParent[parent]?.forEach { node ->
                val mark = if (node.pending) " · 待理解" else ""
                labels.add("  ".repeat(depth) + node.title + mark)
                ordered.add(node)
                walk(node.id, depth + 1)
            }
        }
        walk(-1L, 0)

        AlertDialog.Builder(this)
            .setTitle("摘录")
            .setItems(labels.toTypedArray()) { _, which -> showNodeDialog(ordered[which]) }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun showNodeDialog(node: KnowledgeNode) {
        val actions = arrayOf("更新理解", "继续摘录", "跳转到原文", "理解历史", "删除")
        AlertDialog.Builder(this)
            .setTitle(node.title)
            .setMessage(node.body.take(500))
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> updateUnderstanding(node)
                    1 -> extractChild(node)
                    2 -> jumpToNode(node)
                    3 -> showNodeHistory(node)
                    4 -> {
                        store.deleteNode(node.id)
                        Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun updateUnderstanding(node: KnowledgeNode) {
        val input = EditText(this).apply {
            setText(node.title)
            setSelection(node.title.length)
        }
        AlertDialog.Builder(this)
            .setTitle("更新理解")
            .setView(input)
            .setPositiveButton("保存") { _, _ ->
                val title = input.text.toString().trim().ifEmpty { node.title }
                store.updateNodeUnderstanding(node.id, title)
                Toast.makeText(this, "已更新", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun extractChild(node: KnowledgeNode) {
        val input = EditText(this).apply { hint = "写下你的理解（子摘录标题）" }
        AlertDialog.Builder(this)
            .setTitle("继续摘录")
            .setView(input)
            .setPositiveButton("保存") { _, _ ->
                val title = input.text.toString().trim()
                if (title.isEmpty()) {
                    Toast.makeText(this, "请写下你的理解作为标题", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                store.addNode(bookId, null, node.id, node.cfi, title, node.body, false)
                Toast.makeText(this, "已添加子摘录", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun jumpToNode(node: KnowledgeNode) {
        val cfi = node.cfi
        if (cfi.isNullOrEmpty()) {
            Toast.makeText(this, "没有原文位置", Toast.LENGTH_SHORT).show()
            return
        }
        webView.evaluateJavascript("window.kosGoTo && window.kosGoTo(${JSONObject.quote(cfi)})", null)
    }

    private fun showNodeHistory(node: KnowledgeNode) {
        val history = store.nodeHistory(node.id)
        if (history.isEmpty()) {
            Toast.makeText(this, "没有历史", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = history.map { "${formatTime(it.createdAt)}  ${it.title}" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("理解历史")
            .setItems(labels, null)
            .setNegativeButton("关闭", null)
            .show()
    }

    private fun formatTime(ms: Long): String =
        java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(ms))

    private fun showToc() {
        webView.evaluateJavascript("JSON.stringify(window.kosToc ? window.kosToc() : [])") { value ->
            val decoded = runCatching { JSONTokener(value).nextValue() as? String }.getOrNull() ?: "[]"
            val array = runCatching { JSONArray(decoded) }.getOrElse { JSONArray() }
            if (array.length() == 0) {
                Toast.makeText(this, "书籍没有目录", Toast.LENGTH_SHORT).show()
                return@evaluateJavascript
            }
            val labels = arrayOfNulls<String>(array.length())
            val hrefs = arrayOfNulls<String>(array.length())
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val depth = item.optInt("depth", 0).coerceIn(0, 6)
                labels[i] = "  ".repeat(depth) + item.optString("label", "（无标题）")
                hrefs[i] = item.optString("href", "")
            }
            AlertDialog.Builder(this)
                .setTitle("目录")
                .setItems(labels) { _, which ->
                    val href = hrefs[which] ?: return@setItems
                    if (href.isNotEmpty()) {
                        webView.evaluateJavascript("window.kosGoTo && window.kosGoTo(${JSONObject.quote(href)})", null)
                    }
                }
                .show()
        }
    }

    private fun extractSelection() {
        webView.evaluateJavascript("JSON.stringify(window.kosSelection ? window.kosSelection() : null)") { value ->
            val decoded = runCatching { JSONTokener(value).nextValue() as? String }.getOrNull()
            if (decoded == null || decoded == "null") {
                Toast.makeText(this, "请先在书里选中文字", Toast.LENGTH_SHORT).show()
                return@evaluateJavascript
            }
            val obj = runCatching { JSONObject(decoded) }.getOrNull()
            if (obj == null) {
                Toast.makeText(this, "请先在书里选中文字", Toast.LENGTH_SHORT).show()
                return@evaluateJavascript
            }
            val cfi = obj.optString("cfi", "")
            val text = obj.optString("text", "")
            if (text.isBlank()) {
                Toast.makeText(this, "请先在书里选中文字", Toast.LENGTH_SHORT).show()
                return@evaluateJavascript
            }
            showExtractDialog(cfi, text)
        }
    }

    private fun showSentenceDialog(
        text: String,
        ref: String,
    ) {
        val input = EditText(this).apply { hint = "写下你的理解（作为标题）" }
        val pending = CheckBox(this)
        pending.text = "待理解"
        val layout =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(48, 16, 48, 0)
                addView(input)
                addView(pending)
            }
        AlertDialog.Builder(this)
            .setTitle("摘录")
            .setMessage(text.take(240))
            .setView(layout)
            .setPositiveButton("保存") { _, _ ->
                val title = input.text.toString().trim()
                if (title.isEmpty()) {
                    Toast.makeText(this, "请写下你的理解作为标题", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val id = store.addNode(bookId, null, null, ref, title, text, pending.isChecked)
                Toast.makeText(this, if (id > 0) "已摘录" else "保存失败", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showExtractDialog(
        cfi: String,
        text: String,
    ) {
        val input = EditText(this).apply { hint = "写下你的理解（作为标题）" }
        val pending = CheckBox(this)
        pending.text = "待理解"
        val layout =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(48, 16, 48, 0)
                addView(input)
                addView(pending)
            }
        AlertDialog.Builder(this)
            .setTitle("摘录")
            .setMessage(text.take(240))
            .setView(layout)
            .setPositiveButton("保存") { _, _ ->
                val title = input.text.toString().trim()
                if (title.isEmpty()) {
                    Toast.makeText(this, "请写下你的理解作为标题", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val id = store.addNode(bookId, null, null, cfi, title, text, pending.isChecked)
                Toast.makeText(this, if (id > 0) "已摘录" else "保存失败", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showFlowDialog() {
        val labels = arrayOf("左右翻页", "上下滚动")
        val values = arrayOf("paginated", "scrolled")
        val current = prefs.getString(KEY_FLOW, "paginated") ?: "paginated"
        val selected = values.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("翻页模式")
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                applyFlow(values[which])
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun applyFlow(flow: String) {
        prefs.edit().putString(KEY_FLOW, flow).apply()
        webView.evaluateJavascript("window.kosSetFlow && window.kosSetFlow(${JSONObject.quote(flow)});", null)
    }

    private fun showFontDialog() {
        val labels = arrayOf("小 (100%)", "标准 (115%)", "大 (130%)", "特大 (145%)")
        val values = intArrayOf(100, 115, 130, 145)
        val current = prefs.getInt(KEY_FONT, 100)
        val selected = values.indexOf(current).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("字号")
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                applyFont(values[which])
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun applyFont(percent: Int) {
        prefs.edit().putInt(KEY_FONT, percent).apply()
        webView.evaluateJavascript("window.kosSetFont && window.kosSetFont($percent);", null)
    }

    companion object {
        const val EXTRA_BOOK_ID = "knowledge_book_id"
        private const val PREFS = "knowledge_reader"
        private const val KEY_FONT = "epub_font"
        private const val KEY_FLOW = "epub_flow"
    }

    inner class Bridge {
        @JavascriptInterface
        fun saveProgress(
            cfi: String,
            fraction: Double,
        ) {
            store.updateBookProgress(bookId, cfi, fraction)
        }

        @JavascriptInterface
        fun extract(
            cfi: String,
            text: String,
        ) {
            runOnUiThread { showExtractDialog(cfi, text) }
        }

        @JavascriptInterface
        fun extractSentence(
            text: String,
            ref: String,
        ) {
            runOnUiThread { showSentenceDialog(text, ref) }
        }

        @JavascriptInterface
        fun tick() {
            runOnUiThread {
                webView.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            }
        }
    }
}
