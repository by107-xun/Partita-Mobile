package com.partita.phone

import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject

object AsksView {
    fun count(a: JSONObject?): Int {
        if (a == null) return 0
        return (a.optJSONArray("execApprovals")?.length() ?: 0) +
            (if (a.optJSONObject("pending") != null) 1 else 0) +
            (a.optJSONArray("offers")?.length() ?: 0) + (a.optJSONArray("meetings")?.length() ?: 0) +
            (a.optJSONArray("replies")?.length() ?: 0)
    }

    fun build(ctx: Context, box: LinearLayout, a: JSONObject?, answer: (JSONObject) -> Boolean) {
        box.removeAllViews()
        if (count(a) == 0 || a == null) return

        val p = PhoneTheme.palette(ctx)
        val d = ctx.resources.displayMetrics.density
        fun dp(v: Float) = (v * d).toInt()

        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
            background = PhoneTheme.roundBg(p.surface, p.accent, 16f, d)
        }
        val head = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(8f))
            addView(ImageView(ctx).apply {
                setImageDrawable(UiIcons.drawable(UiIcons.Kind.SPARKLES, p.accent, dp(16f), 1.8f, d))
            }, LinearLayout.LayoutParams(dp(16f), dp(16f)).apply { marginEnd = dp(7f) })
            addView(TextView(ctx).apply {
                text = "等你点头（${count(a)}）"
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(p.textPrimary)
            })
        }
        card.addView(head)

        fun line(t: String, size: Float = 14f, secondary: Boolean = false) = TextView(ctx).apply {
            text = t
            textSize = size
            setTextColor(if (secondary) p.textSecondary else p.textPrimary)
            setPadding(0, dp(4f), 0, dp(2f))
        }

        fun buttons(vararg bs: Pair<String, () -> Boolean>) = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6f), 0, dp(8f))
            val rowBtns = ArrayList<Button>(bs.size)
            bs.forEachIndexed { idx, (label, fn) ->
                val primary = idx == 0
                val btn = Button(ctx).apply {
                    text = label
                    textSize = 13f
                    isAllCaps = false
                    setTextColor(if (primary) p.ctaInk else p.textPrimary)
                    background = PhoneTheme.roundBg(if (primary) p.ctaBg else p.elevated, if (primary) 0 else p.border, 10f, d)
                    minHeight = dp(36f)
                    setPadding(dp(10f), dp(4f), dp(10f), dp(4f))
                    setOnClickListener {
                        if (fn()) {
                            rowBtns.forEach { it.isEnabled = false }
                        }
                    }
                }
                rowBtns.add(btn)
                addView(btn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                    if (idx < bs.lastIndex) marginEnd = dp(8f)
                })
            }
        }

        val execs = a.optJSONArray("execApprovals") ?: JSONArray()
        for (k in 0 until execs.length()) {
            val ex = execs.optJSONObject(k) ?: continue
            val id = ex.optString("id")
            val goal = ex.optString("goal")
            val stepTitle = ex.optString("stepTitle")
            val preview = ex.optString("preview")
            card.addView(line("受控执行待批复：$goal", 14.5f))
            val detail = listOf(stepTitle, preview).filter { it.isNotBlank() }.joinToString(" · ")
            if (detail.isNotBlank()) card.addView(line(detail, 12.5f, true))
            card.addView(buttons(
                "批复放行" to { answer(JSONObject().put("type", "answer").put("kind", "exec").put("id", id).put("ok", true)) },
                "驳回中止" to { answer(JSONObject().put("type", "answer").put("kind", "exec").put("id", id).put("ok", false)) },
            ))
        }

        a.optJSONObject("pending")?.let { pend ->
            card.addView(line("它在等你点头：${pend.optString("what")}", 14.5f))
            pend.optString("detail").takeIf { it.isNotBlank() }?.let { card.addView(line(it, 12.5f, true)) }
            card.addView(buttons(
                "允许" to { answer(JSONObject().put("type", "answer").put("kind", "pending").put("ok", true)) },
                "不用" to { answer(JSONObject().put("type", "answer").put("kind", "pending").put("ok", false)) },
            ))
        }

        val offers = a.optJSONArray("offers") ?: JSONArray()
        for (k in 0 until offers.length()) {
            val o = offers.optJSONObject(k) ?: continue
            card.addView(line(o.optString("ask"), 14.5f))
            val why = o.optString("why")
            card.addView(line("从「${o.optString("from")}」想到的${if (why.isNotBlank()) "：$why" else ""}", 12.5f, true))
            val id = o.optString("id")
            card.addView(buttons(
                "去办" to { answer(JSONObject().put("type", "answer").put("kind", "event").put("id", id).put("ok", true)) },
                "不用" to { answer(JSONObject().put("type", "answer").put("kind", "event").put("id", id).put("ok", false)) },
            ))
        }

        val replies = a.optJSONArray("replies") ?: JSONArray()
        for (k in 0 until replies.length()) {
            val r = replies.optJSONObject(k) ?: continue
            card.addView(line("${r.optString("who")} 在等你回：「${r.optString("msg")}」", 14.5f))
            card.addView(line("点一种就复制，去微信粘贴（它不会替你发）", 12f, true))
            val drafts = r.optJSONArray("drafts") ?: JSONArray()
            for (j in 0 until drafts.length()) {
                val draft = drafts.optString(j)
                if (draft.isEmpty()) continue
                card.addView(Button(ctx).apply {
                    text = draft
                    textSize = 13f
                    isAllCaps = false
                    setTextColor(p.textPrimary)
                    background = PhoneTheme.roundBg(p.elevated, p.border, 10f, d)
                    minHeight = dp(38f)
                    setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
                    setOnClickListener {
                        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                        cm?.setPrimaryClip(android.content.ClipData.newPlainText("回复", draft))
                        android.widget.Toast.makeText(ctx, "复制好了，去微信粘贴", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(6f) })
            }
            val id = r.optString("id")
            card.addView(buttons("不用回" to { answer(JSONObject().put("type", "answer").put("kind", "reply").put("id", id)) }))
        }

        val meetings = a.optJSONArray("meetings") ?: JSONArray()
        for (k in 0 until meetings.length()) {
            val m = meetings.optJSONObject(k) ?: continue
            card.addView(line("「${m.optString("source")}」里像是要你做的 —— 要记进待办吗？", 14.5f))
            val items = m.optJSONArray("items") ?: JSONArray()
            val checks = mutableListOf<Pair<Int, CheckBox>>()
            for (j in 0 until items.length()) {
                val it = items.optJSONObject(j) ?: continue
                val cb = CheckBox(ctx).apply {
                    text = "${it.optString("title")}\n（${it.optString("why")}）${it.optString("quote")}"
                    textSize = 13f
                    setTextColor(p.textPrimary)
                    isChecked = true
                }
                checks += it.optInt("i") to cb
                card.addView(cb, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            }
            val id = m.optLong("id")
            card.addView(buttons(
                "记下勾的" to {
                    val picks = JSONArray()
                    for ((i, cb) in checks) if (cb.isChecked) picks.put(JSONObject().put("i", i))
                    answer(JSONObject().put("type", "answer").put("kind", "meeting").put("id", id).put("picks", picks))
                },
                "都不用" to { answer(JSONObject().put("type", "answer").put("kind", "meeting").put("id", id).put("picks", JSONArray())) },
            ))
        }

        box.addView(card, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }
}
