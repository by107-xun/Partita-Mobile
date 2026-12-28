package com.partita.phone

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.ComponentActivity

class NotesActivity : ComponentActivity() {
    private lateinit var listBox: LinearLayout
    private lateinit var summaryView: TextView
    private lateinit var searchEdit: EditText
    private var filter = "all"
    private var lastVersion = -1
    private val ui = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            if (PhoneService.notesVersion != lastVersion) render()
            ui.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val d = resources.displayMetrics.density
        val pad = (14 * d).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        val headRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        headRow.addView(TextView(this).apply {
            text = "便签"
            textSize = 22f
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        headRow.addView(Button(this).apply {
            text = "+ 新建"
            setOnClickListener {
                startActivity(Intent(this@NotesActivity, QuickNoteSheetActivity::class.java).putExtra(QuickNoteSheetActivity.EXTRA_SOURCE, "app"))
            }
        })
        root.addView(headRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        summaryView = TextView(this).apply {
            textSize = 12f
            setPadding(0, (4 * d).toInt(), 0, (6 * d).toInt())
        }
        root.addView(summaryView)

        val tabs = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val filters = listOf("all" to "全部", "local" to "仅本机", "work" to "工作", "life" to "生活", "archived" to "归档")
        for ((key, label) in filters) {
            tabs.addView(Button(this).apply {
                text = label
                textSize = 11f
                setPadding((6 * d).toInt(), (4 * d).toInt(), (6 * d).toInt(), (4 * d).toInt())
                setOnClickListener { filter = key; render() }
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        }
        root.addView(tabs, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        searchEdit = EditText(this).apply {
            hint = "搜索便签标题或正文…"
            isSingleLine = true
            textSize = 14f
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) { render() }
            })
        }
        root.addView(searchEdit, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        listBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply { addView(listBox, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)) }
        root.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))

        setContentView(root)
    }

    override fun onResume() {
        super.onResume()
        render()
        ui.postDelayed(tick, 1000)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(tick)
    }

    private fun render() {
        lastVersion = PhoneService.notesVersion
        val all = NoteStore.listAll(this).filter { !it.deleted }
        val dirtyCount = all.count { it.dirty }
        summaryView.text = "共 ${all.count { !it.archived }} 条活跃便签" +
            (if (dirtyCount > 0) " · $dirtyCount 条待同步电脑" else " · 已同步")

        val q = searchEdit.text.toString().trim().lowercase()
        val shown = all.filter { n ->
            val matchTab = when (filter) {
                "archived" -> n.archived
                "local" -> !n.archived && n.localOnly
                "work" -> !n.archived && n.domain == "work"
                "life" -> !n.archived && n.domain == "life"
                else -> !n.archived
            }
            matchTab && (q.isEmpty() || n.title.lowercase().contains(q) || n.body.lowercase().contains(q))
        }

        val d = resources.displayMetrics.density
        listBox.removeAllViews()
        if (shown.isEmpty()) {
            listBox.addView(TextView(this).apply {
                text = "当前分类下还没有便签，点右上角「+ 新建」或在系统备忘录点分享→桌宠即可记下。"
                textSize = 14f
                setPadding(0, (16 * d).toInt(), 0, 0)
            })
            return
        }

        for (n in shown) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding((10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt(), (10 * d).toInt())
                setBackgroundColor(if (n.localOnly) 0x18F0B446 else 0x10000000)
                setOnClickListener {
                    startActivity(
                        Intent(this@NotesActivity, QuickNoteSheetActivity::class.java)
                            .putExtra(QuickNoteSheetActivity.EXTRA_NOTE_ID, n.id)
                            .putExtra(QuickNoteSheetActivity.EXTRA_SOURCE, "app"),
                    )
                }
            }
            val tags = buildString {
                if (n.pinned) append("[置顶] ")
                if (n.localOnly) append("[本机] ")
                append(if (n.domain == "work") "[工作] " else "[生活] ")
                val cl = NoteSyncModel.checklistBadge(n.body)
                if (cl.isNotEmpty()) append("$cl ")
                append(NoteSyncModel.displayTitle(n, 32))
                if (n.dirty) append("（待同步）")
            }
            card.addView(TextView(this).apply {
                text = tags
                textSize = 15f
            })
            val preview = n.body.replace("\n", " ").trim().take(80)
            if (preview.isNotEmpty()) {
                card.addView(TextView(this).apply {
                    text = preview
                    textSize = 12f
                    setPadding(0, (3 * d).toInt(), 0, 0)
                })
            }
            val lp = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = (8 * d).toInt()
            }
            listBox.addView(card, lp)
        }
    }
}
