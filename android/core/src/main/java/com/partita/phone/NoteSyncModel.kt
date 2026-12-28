package com.partita.phone

import org.json.JSONArray
import org.json.JSONObject

data class NoteRecord(
    val id: String,
    val title: String = "",
    val body: String = "",
    val domain: String = "life",
    val localOnly: Boolean = false,
    val tags: List<String> = emptyList(),
    val pinned: Boolean = false,
    val archived: Boolean = false,
    val deleted: Boolean = false,
    val source: String = "app",
    val originApp: String = "",
    val createdAt: Long = 0L,
    val updatedAt: Long = 0L,
    val rev: Int = 1,
    val dirty: Boolean = false,
    val linkedTodoId: Int? = null,
) {
    fun toWireJson(): JSONObject = JSONObject().apply {
        put("id", id)
        if (title.isNotBlank()) put("title", title)
        put("body", body)
        put("domain", if (domain == "work") "work" else "life")
        put("localOnly", localOnly)
        if (tags.isNotEmpty()) put("tags", JSONArray(tags))
        put("pinned", pinned)
        put("archived", archived)
        put("deleted", deleted)
        put("source", source)
        if (originApp.isNotBlank()) put("originApp", originApp)
        put("createdAt", createdAt)
        put("updatedAt", updatedAt)
        put("rev", rev)
        if (linkedTodoId != null) put("linkedTodoId", linkedTodoId)
    }

    fun toStorageJson(): JSONObject = toWireJson().apply {
        put("dirty", dirty)
    }

    companion object {
        fun fromJson(j: JSONObject, defaultDirty: Boolean = false): NoteRecord? {
            val id = j.optString("id").trim()
            if (id.isEmpty()) return null
            val tags = mutableListOf<String>()
            val arr = j.optJSONArray("tags")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val t = arr.optString(i).trim()
                    if (t.isNotEmpty()) tags.add(t)
                }
            }
            val linked = if (j.has("linkedTodoId") && !j.isNull("linkedTodoId")) j.optInt("linkedTodoId", -1).takeIf { it > 0 } else null
            return NoteRecord(
                id = id,
                title = j.optString("title", "").trim(),
                body = j.optString("body", ""),
                domain = if (j.optString("domain") == "work") "work" else "life",
                localOnly = j.optBoolean("localOnly", false),
                tags = tags,
                pinned = j.optBoolean("pinned", false),
                archived = j.optBoolean("archived", false),
                deleted = j.optBoolean("deleted", false),
                source = j.optString("source", "app").ifBlank { "app" },
                originApp = j.optString("originApp", "").trim(),
                createdAt = j.optLong("createdAt", 0L),
                updatedAt = j.optLong("updatedAt", 0L),
                rev = j.optInt("rev", 1).coerceAtLeast(1),
                dirty = j.optBoolean("dirty", defaultDirty),
                linkedTodoId = linked,
            )
        }
    }
}

object NoteSyncModel {
    private val SENSITIVE_RE = Regex(
        """(?:密码|口令|通行码|门禁(?:码|密码)?|开锁码|取件密码|pin码?|secret|api[\s_-]?key|access[\s_-]?token|私钥|密钥|秘钥|sk-[A-Za-z0-9]{10,}|身份证(?:号)?|银行卡(?:号)?|卡号\s*[:：是]|账号.{0,8}(?:密码|[:：是])|wifi.{0,6}(?:密码|口令))""",
        RegexOption.IGNORE_CASE,
    )
    private val CHECKBOX_RE = Regex("""^\s*(?:[-*•]\s*)?\[([ xX✓√])\]\s+(.+?)\s*$""")

    fun containsSensitiveContent(title: String, body: String): Boolean =
        SENSITIVE_RE.containsMatchIn("$title\n$body")

    fun shouldAcceptRemote(local: NoteRecord?, remote: NoteRecord): Boolean {
        if (local == null) return true
        if (remote.updatedAt != local.updatedAt) return remote.updatedAt > local.updatedAt
        if (remote.rev != local.rev) return remote.rev > local.rev
        return true
    }

    fun displayTitle(note: NoteRecord, maxChars: Int = 26): String {
        val raw = note.title.trim().ifEmpty {
            note.body.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
                ?.replace(Regex("""^(?:[-*•]\s*)?\[[ xX✓√]\]\s*"""), "")
                ?: "无标题便签"
        }
        return if (raw.length <= maxChars) raw else raw.take(maxChars - 1) + "…"
    }

    fun checklistBadge(body: String): String {
        var open = 0
        var done = 0
        for (line in body.lineSequence()) {
            val m = CHECKBOX_RE.matchEntire(line) ?: continue
            if (m.groupValues[1] == " ") open++ else done++
        }
        val total = open + done
        if (total == 0) return ""
        return if (open == 0) "☑" else "☐ $done/$total"
    }

    fun sortActiveForWidget(notes: List<NoteRecord>, maxItems: Int = 5): List<NoteRecord> =
        notes.asSequence()
            .filter { !it.deleted && !it.archived }
            .sortedWith(compareByDescending<NoteRecord> { it.pinned }.thenByDescending { it.updatedAt })
            .take(maxItems)
            .toList()
}
