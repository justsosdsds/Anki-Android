// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.knowledge

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.database.sqlite.SQLiteException
import android.os.Bundle
import android.view.ActionMode
import android.view.Menu
import android.view.MenuInflater
import android.view.View
import android.view.Window
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import com.ichi2.anki.AnkiActivity
import com.ichi2.anki.R
import org.json.JSONObject
import java.io.File

/**
 * Reader for one document: HTML in an iframe, text/Markdown rendered directly.
 */
class KnowledgeActivity : AnkiActivity() {
    private lateinit var webView: WebView
    private lateinit var titleView: TextView
    private lateinit var toolbar: androidx.appcompat.widget.Toolbar

    private val store by lazy { KnowledgeStore(this) }
    private val prefs by lazy { getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    private var docId: Long = -1L
    private var pageReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_knowledge)

        titleView = findViewById(R.id.knowledge_title)
        titleView.isSelected = true
        toolbar = findViewById(R.id.knowledge_toolbar)
        toolbar.setNavigationOnClickListener { finish() }
        toolbar.inflateMenu(R.menu.knowledge_reader_actions)
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_knowledge_zoom -> {
                    showZoomDialog()
                    true
                }
                R.id.action_knowledge_source -> {
                    startActivity(
                        Intent(this, SourceEditorActivity::class.java)
                            .putExtra(EXTRA_DOC_ID, docId),
                    )
                    true
                }
                else -> false
            }
        }
        titleView.setOnClickListener { renameDoc() }

        webView = findViewById(R.id.knowledge_webview)
        applyWindowInsets()
        configureWebView()
        webView.loadUrl("file:///android_asset/knowledge/reader.html")

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() = finish()
            },
        )

        docId = intent.getLongExtra(EXTRA_DOC_ID, -1L)
        handleProcessText(intent)
        suppressSystemSelectionMenu()
    }

    private fun suppressSystemSelectionMenu() {
        val original = window.callback
        window.callback =
            object : Window.Callback by original {
                override fun onWindowStartingActionMode(callback: ActionMode.Callback?): ActionMode =
                    EmptyActionMode(this@KnowledgeActivity)

                override fun onWindowStartingActionMode(
                    callback: ActionMode.Callback?,
                    type: Int,
                ): ActionMode = EmptyActionMode(this@KnowledgeActivity)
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

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        docId = intent.getLongExtra(EXTRA_DOC_ID, docId)
        handleProcessText(intent)
        if (pageReady && docId > 0) openRequestedDoc()
    }

    private fun handleProcessText(intent: Intent?) {
        if (intent == null || intent.action != Intent.ACTION_PROCESS_TEXT) return
        val text = intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()?.trim()
        if (text.isNullOrEmpty()) return
        val lastId = prefs.getLong(KEY_LAST_DOC, -1L)
        val doc = if (lastId > 0) readDocSafely(lastId) else null
        if (doc == null) {
            Toast.makeText(this, "先在增量阅读里打开一篇文章", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("抽取到《${doc.name}》")
            .setMessage(text.take(300))
            .setPositiveButton("抽取") { _, _ ->
                appendExtract("extract", doc.id, text, text)
                Toast.makeText(this, "已抽取 ${text.length} 字", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    override fun onResume() {
        super.onResume()
        suppressSystemSelectionMenu()
        if (pageReady && docId > 0) {
            openRequestedDoc()
        }
    }

    private fun applyWindowInsets() {
        val root = findViewById<View>(R.id.knowledge_root)
        val web = findViewById<View>(R.id.knowledge_webview)
        ViewCompat.setOnApplyWindowInsetsListener(root) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            toolbar.updatePadding(top = bars.top)
            web.updatePadding(bottom = bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(root)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView() {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            allowFileAccess = true
            allowContentAccess = false
            textZoom = prefs.getInt(KEY_ZOOM, 100)
        }
        webView.addJavascriptInterface(Bridge(), "KOS")
        webView.webChromeClient =
            object : android.webkit.WebChromeClient() {
                override fun onConsoleMessage(msg: android.webkit.ConsoleMessage): Boolean {
                    android.util.Log.i("KOSWeb", "${msg.messageLevel()} ${msg.message()} @${msg.sourceId()}:${msg.lineNumber()}")
                    return true
                }
            }
        webView.webViewClient =
            object : WebViewClient() {
                override fun onPageFinished(
                    view: WebView,
                    url: String,
                ) {
                    pageReady = true
                    val night = com.ichi2.themes.Themes.isNightTheme
                    webView.setBackgroundColor(if (night) 0xFF0D1117.toInt() else 0xFFFFFFFF.toInt())
                    webView.evaluateJavascript(
                        "window.setNightMode && window.setNightMode($night);",
                        null,
                    )
                    webView.evaluateJavascript(
                        "window.setReaderZoom && window.setReaderZoom(${prefs.getInt(KEY_ZOOM, 100)});",
                        null,
                    )
                    openRequestedDoc()
                }
            }
    }

    private fun readDocSafely(id: Long): KnowledgeDoc? {
        return try {
            if (store.docFormat(id)?.equals("epub", ignoreCase = true) == true) {
                Toast.makeText(this, "旧版 EPUB 未正确解析，请返回资料库重新导入原文件", Toast.LENGTH_LONG).show()
                null
            } else {
                store.get(id)
            }
        } catch (error: SQLiteException) {
            Toast.makeText(this, "无法打开资料，正文可能过大或已损坏，请分章重新导入", Toast.LENGTH_LONG).show()
            null
        }
    }

    private fun openRequestedDoc() {
        val id = if (docId > 0) docId else prefs.getLong(KEY_LAST_DOC, -1L)
        val doc = if (id > 0) readDocSafely(id) else null
        if (doc == null) {
            finish()
            return
        }
        docId = doc.id
        prefs.edit().putLong(KEY_LAST_DOC, doc.id).apply()
        titleView.text = doc.name
        titleView.isSelected = true
        val payload =
            JSONObject().apply {
                put("id", doc.id)
                put("title", doc.name)
                put("format", doc.format)
                put("content", doc.content)
                put("scroll", doc.scroll)
            }
        webView.evaluateJavascript("window.showReader($payload);", null)
    }

    private fun renameDoc() {
        val doc = readDocSafely(docId) ?: return
        val input = android.widget.EditText(this).apply {
            setText(doc.name)
            setSelection(doc.name.length)
        }
        AlertDialog.Builder(this)
            .setTitle("重命名")
            .setView(input)
            .setPositiveButton("确定") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { doc.name }
                store.renameDoc(doc.id, name)
                titleView.text = name
                webView.evaluateJavascript(
                    "var t=document.getElementById('doc-title'); if (t) t.textContent=${JSONObject.quote(name)};",
                    null,
                )
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showZoomDialog() {
        val labels = arrayOf("80%", "100%", "125%", "150%", "175%")
        val values = intArrayOf(80, 100, 125, 150, 175)
        val current = prefs.getInt(KEY_ZOOM, 100)
        val selected = values.indexOf(current).coerceAtLeast(1)
        AlertDialog.Builder(this)
            .setTitle("缩放")
            .setSingleChoiceItems(labels, selected) { dialog, which ->
                applyZoom(values[which])
                dialog.dismiss()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun applyZoom(percent: Int) {
        prefs.edit().putInt(KEY_ZOOM, percent).apply()
        webView.settings.textZoom = percent
        webView.evaluateJavascript("window.setReaderZoom && window.setReaderZoom($percent);", null)
    }

    private fun showSentenceExtract(
        docId: Long,
        text: String,
        ref: String,
    ) {
        val input = android.widget.EditText(this).apply { hint = "写下你的理解（作为标题）" }
        val pending = android.widget.CheckBox(this)
        pending.text = "待理解"
        val layout =
            android.widget.LinearLayout(this).apply {
                orientation = android.widget.LinearLayout.VERTICAL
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
                    toast("请写下你的理解作为标题")
                    return@setPositiveButton
                }
                val nodeId = store.addNode(null, docId, null, ref, title, text, pending.isChecked)
                toast(if (nodeId > 0) "已摘录" else "保存失败")
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun appendExtract(
        kind: String,
        targetDocId: Long,
        text: String,
        html: String,
    ) {
        val dir = File(filesDir, "knowledge")
        dir.mkdirs()
        val record =
            JSONObject().apply {
                put("kind", kind)
                put("doc_id", targetDocId)
                put("text", text)
                put("html", html)
                put("ts", System.currentTimeMillis())
            }
        File(dir, "extracts.jsonl").appendText(record.toString() + "\n")
    }

    private fun toast(message: String) {
        runOnUiThread { Toast.makeText(this, message, Toast.LENGTH_SHORT).show() }
    }

    inner class Bridge {
        @JavascriptInterface
        fun saveScroll(
            id: Long,
            y: Int,
        ) {
            store.updateScroll(id, y)
        }

        @JavascriptInterface
        fun getHighlights(id: Long): String = store.highlights(id)

        @JavascriptInterface
        fun addHighlight(
            id: Long,
            text: String,
        ) {
            store.addHighlight(id, text)
            toast("已高亮")
        }

        @JavascriptInterface
        fun removeHighlight(
            id: Long,
            text: String,
        ) {
            store.removeHighlight(id, text)
        }

        @JavascriptInterface
        fun saveContent(
            id: Long,
            content: String,
        ) {
            store.updateContent(id, content)
        }

        @JavascriptInterface
        fun refine(
            id: Long,
            text: String,
            html: String,
        ) {
            runOnUiThread {
                val input = android.widget.EditText(this@KnowledgeActivity).apply { hint = "精炼名称" }
                AlertDialog.Builder(this@KnowledgeActivity)
                    .setTitle("精炼")
                    .setView(input)
                    .setPositiveButton("确定") { _, _ ->
                        val name = input.text.toString().trim().ifEmpty { "精炼" }
                        webView.evaluateJavascript("window.applyRefine(${JSONObject.quote(name)});", null)
                    }
                    .setNegativeButton("取消") { _, _ ->
                        webView.evaluateJavascript("window.__kosRefine = null;", null)
                    }
                    .show()
            }
        }

        @JavascriptInterface
        fun extract(
            id: Long,
            text: String,
            html: String,
        ) {
            appendExtract("extract", id, text, html)
            toast("已抽取 ${text.length} 字（已暂存）")
        }

        @JavascriptInterface
        fun tick() {
            runOnUiThread {
                webView.performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            }
        }

        @JavascriptInterface
        fun extractSentence(
            docId: Long,
            text: String,
            ref: String,
        ) {
            runOnUiThread { showSentenceExtract(docId, text, ref) }
        }

        @JavascriptInterface
        fun createCloze(
            id: Long,
            text: String,
        ) {
            appendExtract("cloze", id, text, text)
            toast("已暂存制卡内容（V1）")
        }
    }

    companion object {
        const val EXTRA_DOC_ID = "knowledge_doc_id"
        private const val PREFS = "knowledge_reader"
        private const val KEY_LAST_DOC = "last_doc_id"
        private const val KEY_ZOOM = "text_zoom"
    }
}

