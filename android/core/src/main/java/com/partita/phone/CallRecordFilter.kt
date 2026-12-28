package com.partita.phone

import java.net.URLEncoder

object CallRecordFilter {
    private val AUDIO_EXTS = setOf(
        "m4a", "mp3", "aac", "wav", "amr", "awb", "ogg", "opus", "3gp", "3gpp", "flac", "mp4",
    )

    private val NON_CALL_DIR_PREFIXES = listOf(
        "ringtones/", "notifications/", "alarms/", "podcasts/", "audiobooks/", "download/", "downloads/",
    )

    private val WECHAT_RE = Regex("微信|wechat|weixin|micromsg", RegexOption.IGNORE_CASE)
    private val QQ_RE = Regex("(?:^|[\\s_\\-@/])qq(?:$|[\\s_\\-@/]|语音|通话)|mobileqq|\\btim\\b", RegexOption.IGNORE_CASE)
    private val APP_CALL_DIR_RE = Regex(
        "(?:^|/)(?:appcall|app_call|app_rec|应用通话|应用录音)(?:/|$)",
        RegexOption.IGNORE_CASE,
    )
    private val CALL_DIR_RE = Regex(
        "(?:^|/)(?:record/call|recordings/call|call_rec|callrecord|call\\s*recordings|call\\s*record|通话录音|电话录音|sound_recorder/call_rec|sounds/callrecord|record/callrecord)(?:/|$)",
        RegexOption.IGNORE_CASE,
    )
    private val CALL_NAME_RE = Regex(
        "(?:通话录音|电话录音|微信通话|微信语音|qq通话|qq语音|callrecord|call_rec)",
        RegexOption.IGNORE_CASE,
    )

    fun isSupportedAudioFile(fileName: String): Boolean {
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return ext in AUDIO_EXTS
    }

    fun classifyCallRecordPath(relPath: String, fileName: String, fromCustomTree: Boolean = false): String? {
        val cleanName = fileName.trim()
        if (cleanName.isEmpty() || !isSupportedAudioFile(cleanName)) return null
        if (cleanName.startsWith("mic-", ignoreCase = true)) return null

        val normPath = relPath.replace('\\', '/').trimStart('/').lowercase()
        val combined = "$normPath/$cleanName"

        if (!fromCustomTree) {
            if (NON_CALL_DIR_PREFIXES.any { normPath.startsWith(it) }) return null
            val inAppCallDir = APP_CALL_DIR_RE.containsMatchIn(normPath)
            val inCallDir = CALL_DIR_RE.containsMatchIn(normPath)
            val looksCallName = CALL_NAME_RE.containsMatchIn(cleanName)
            if (!inAppCallDir && !inCallDir && !looksCallName) return null
        }

        if (WECHAT_RE.containsMatchIn(combined)) return "wechat"
        if (QQ_RE.containsMatchIn(combined)) return "qq"
        if (APP_CALL_DIR_RE.containsMatchIn(normPath) || Regex("飞书|钉钉|feishu|dingtalk|telegram", RegexOption.IGNORE_CASE).containsMatchIn(cleanName)) {
            return "app"
        }
        return "phone"
    }

    data class CallHint(val channel: String, val contact: String?)

    private val CALL_NOTIFY_CUE_RE = Regex("语音通话|视频通话|邀请你.{0,6}通话|正在通话|通话中|语音聊天|来电")
    private val INVALID_HINT_RE = Regex("^(?:微信|QQ|TIM|飞书|钉钉|语音通话|视频通话|通话中|正在通话|有人|联系人|未知)$", RegexOption.IGNORE_CASE)

    fun extractCallHintFromNotification(pkg: String, title: String, text: String): CallHint? {
        val channel = when (pkg) {
            "com.tencent.mm" -> "wechat"
            "com.tencent.mobileqq", "com.tencent.tim" -> "qq"
            "com.ss.android.lark", "com.alibaba.android.rimet" -> "app"
            else -> return null
        }
        val t = title.trim()
        val b = text.trim()
        val full = "$t $b"
        if (!CALL_NOTIFY_CUE_RE.containsMatchIn(full)) return null

        val fromBody = Regex("(?:正在与|与)([^\\s，,。：:]{1,16}?)(?:语音|视频)?通话").find(b)?.groupValues?.getOrNull(1)?.trim()
        val fromInvite = Regex("^([^\\s，,。：:]{1,16})\\s*邀请你").find(b)?.groupValues?.getOrNull(1)?.trim()
        val rawCandidate = when {
            !fromBody.isNullOrEmpty() -> fromBody
            !fromInvite.isNullOrEmpty() -> fromInvite
            t.isNotEmpty() && !CALL_NOTIFY_CUE_RE.containsMatchIn(t) -> t
            else -> null
        }
        val cleaned = rawCandidate
            ?.replace(Regex("[（(][^）)]{0,16}[）)]$"), "")
            ?.trim()
            ?.takeIf { it.isNotEmpty() && it.length <= 20 && !INVALID_HINT_RE.matches(it) }
        return CallHint(channel = channel, contact = cleaned)
    }

    fun buildCallUploadName(channel: String, originalName: String, contactHint: String?): String {
        val safeCh = if (channel in setOf("phone", "wechat", "qq", "app")) channel else "phone"
        val cleanHint = contactHint?.trim()?.take(20)?.takeIf { it.isNotEmpty() && !INVALID_HINT_RE.matches(it) }
        val encodedHint = if (cleanHint != null) URLEncoder.encode(cleanHint, "UTF-8").replace("+", "%20") else "unknown"
        val safeOrig = originalName
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .replace(Regex("[<>:\"/\\\\|?*\\u0000-\\u001f]"), "_")
            .trim()
            .ifEmpty { "call.m4a" }
            .take(96)
        return "callrec__${safeCh}__${encodedHint}__$safeOrig"
    }
}
