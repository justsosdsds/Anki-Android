// SPDX-License-Identifier: GPL-3.0-or-later
package com.ichi2.anki.knowledge

import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.Toast
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.updatePadding
import com.ichi2.anki.AnkiActivity
import com.ichi2.anki.R

class SourceEditorActivity : AnkiActivity() {
    private val store by lazy { KnowledgeStore(this) }

    private var docId: Long = -1L
    private lateinit var edit: EditText
    private lateinit var toolbar: androidx.appcompat.widget.Toolbar

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_source_editor)

        toolbar = findViewById(R.id.source_editor_toolbar)
        edit = findViewById(R.id.source_editor_text)

        toolbar.setTitle("编辑源码")
        toolbar.setNavigationOnClickListener { finish() }
        toolbar.inflateMenu(R.menu.source_editor_actions)
        toolbar.setOnMenuItemClickListener { item ->
            if (item.itemId == R.id.action_source_editor_save) {
                save()
                true
            } else {
                false
            }
        }

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.source_editor_root)) { _, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            toolbar.updatePadding(top = bars.top)
            edit.updatePadding(bottom = bars.bottom)
            insets
        }
        ViewCompat.requestApplyInsets(findViewById<View>(R.id.source_editor_root))

        docId = intent.getLongExtra(KnowledgeActivity.EXTRA_DOC_ID, -1L)
        val doc = if (docId > 0) store.get(docId) else null
        if (doc == null) {
            Toast.makeText(this, "文章不存在", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        edit.setText(doc.content)
        edit.setSelection(0)
    }

    private fun save() {
        if (docId <= 0) return
        store.updateContent(docId, edit.text.toString())
        Toast.makeText(this, "已保存", Toast.LENGTH_SHORT).show()
        finish()
    }
}
