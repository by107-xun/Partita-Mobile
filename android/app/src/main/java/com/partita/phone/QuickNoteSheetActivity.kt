package com.partita.phone

import android.app.Activity
import android.content.ClipboardManager
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class QuickNoteSheetActivity : Activity() {
    companion object {
        const val EXTRA_NOTE_ID = "note_id"
        const val EXTRA_SOURCE = "source"
    }

    private var editingNote: NoteRecord? = null
    private lateinit var titleEdit: EditText
    private lateinit var bodyEdit: EditText
    private lateinit var localOnlyCheck: CheckBox
    private lateinit var workDomainCheck: CheckBox
    private lateinit var pinnedCheck: CheckBox

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val noteId = intent?.getStringExtra(EXTRA_NOTE_ID)?.trim().orEmpty()
        val source = intent?.getStringExtra(EXTRA_SOURCE)?.trim().orEmpty().ifEmpty { "app" }
        editingNote = if (noteId.isNotEmpty()) NoteStore.get(this, noteId) else null

        val d = resources.displayMetrics.density
        val pad = (16 * d).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        val header = TextView(this).apply {
            text = if (editingNote == null) "📝 桌宠快记" else "📝 便签详情"
            textSize = 18f
            setPadding(0, 0, 0, (8 * d).toInt())
        }
        root.addView(header)

        val quickRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, (6 * d).toInt())
        }
        quickRow.addView(Button(this).apply {
            text = "📋 粘贴剪贴板"
            textSize = 12f
            setOnClickListener { pasteClipboard() }
        })
        quickRow.addView(Button(this).apply {
            text = "☐ 插入待办行"
            textSize = 12f
            setOnClickListener {
                val cur = bodyEdit.text.toString()
                val prefix = if (cur.isEmpty() || cur.endsWith("\n")) "- [ ] " else "\n- [ ] "
                bodyEdit.append(prefix)
                bodyEdit.setSelection(bodyEdit.text.length)
            }
        })
        root.addView(quickRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        titleEdit = EditText(this).apply {
            hint = "标题（选填，桌面小组件只显标题）"
            textSize = 15f
            isSingleLine = true
            setText(editingNote?.title.orEmpty())
        }
        root.addView(titleEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        bodyEdit = EditText(this).apply {
            hint = "记下待办、密码/门禁（自动锁仅本机）或随手想法…"
            textSize = 15f
            minLines = 4
            maxLines = 10
            gravity = Gravity.TOP or Gravity.START
            setText(editingNote?.body.orEmpty())
        }
        root.addView(bodyEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val optRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, (6 * d).toInt(), 0, (6 * d).toInt())
        }
        localOnlyCheck = CheckBox(this).apply {
            text = "🔒 仅本机"
            isChecked = editingNote?.localOnly ?: PhoneService.privacy
        }
        workDomainCheck = CheckBox(this).apply {
            text = "💼 工作"
            isChecked = editingNote?.domain == "work"
            setOnCheckedChangeListener { _, checked ->
                if (checked) localOnlyCheck.isChecked = true
            }
        }
        pinnedCheck = CheckBox(this).apply {
            text = "📌 置顶"
            isChecked = editingNote?.pinned ?: false
        }
        optRow.addView(localOnlyCheck)
        optRow.addView(workDomainCheck)
        optRow.addView(pinnedCheck)
        root.addView(optRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val btnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, (8 * d).toInt(), 0, 0)
        }
        if (editingNote != null) {
            btnRow.addView(Button(this).apply {
                text = "删除"
                setOnClickListener {
                    val id = editingNote?.id ?: return@setOnClickListener
                    NoteStore.softDelete(this@QuickNoteSheetActivity, id)
                    Toast.makeText(this@QuickNoteSheetActivity, "已删除便签", Toast.LENGTH_SHORT).show()
                    finish()
                }
            })
        }
        btnRow.addView(Button(this).apply {
            text = "取消"
            setOnClickListener { finish() }
        })
        btnRow.addView(Button(this).apply {
            text = "保存"
            setOnClickListener {
                val t = titleEdit.text.toString().trim()
                val b = bodyEdit.text.toString().trim()
                if (t.isEmpty() && b.isEmpty()) {
                    Toast.makeText(this@QuickNoteSheetActivity, "先写点内容再保存", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                val saved = NoteStore.saveLocal(
                    ctx = this@QuickNoteSheetActivity,
                    id = editingNote?.id,
                    title = t,
                    body = b.ifEmpty { t },
                    domain = if (workDomainCheck.isChecked) "work" else "life",
                    localOnly = localOnlyCheck.isChecked,
                    pinned = pinnedCheck.isChecked,
                    archived = editingNote?.archived ?: false,
                    source = editingNote?.source ?: source,
                )
                val msg = if (saved.localOnly) "已保存（🔒 仅本机）" else "已保存并同步"
                Toast.makeText(this@QuickNoteSheetActivity, msg, Toast.LENGTH_SHORT).show()
                finish()
            }
        })
        root.addView(btnRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
        window?.setLayout(MATCH_PARENT, WRAP_CONTENT)
        if (editingNote == null) {
            bodyEdit.requestFocus()
            window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)
        }
    }

    private fun pasteClipboard() {
        val cm = getSystemService(ClipboardManager::class.java)
        val txt = cm?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()?.trim().orEmpty()
        if (txt.isEmpty()) {
            Toast.makeText(this, "剪贴板为空", Toast.LENGTH_SHORT).show()
            return
        }
        if (bodyEdit.text.isEmpty()) bodyEdit.setText(txt) else bodyEdit.append("\n$txt")
        bodyEdit.setSelection(bodyEdit.text.length)
        if (NoteSyncModel.containsSensitiveContent(titleEdit.text.toString(), bodyEdit.text.toString())) {
            localOnlyCheck.isChecked = true
        }
    }
}
