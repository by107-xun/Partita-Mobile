package com.partita.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.TimeUnit

class PhoneService : Service() {
    data class PhoneTodoItem(
        val id: Int,
        val what: String,
        val dueAt: String,
        val origin: String,
        val watched: Boolean,
    )

    data class PhoneSmartPort(
        val label: String,
        val powerW: Double,
        val protocol: String,
        val active: Boolean,
    )

    data class PhoneSmartMetric(
        val label: String,
        val value: String,
        val sub: String,
        val active: Boolean,
    )

    data class PhoneQuickSlider(
        val entityId: String,
        val domain: String,
        val label: String,
        val value: Int,
        val min: Int,
        val max: Int,
        val unit: String,
    )

    data class PhoneQuickSelect(
        val entityId: String,
        val label: String,
        val current: String,
        val options: List<String>,
    )

    data class PhoneSmartDevice(
        val deviceKey: String,
        val alias: String,
        val domains: List<String>,
        val online: Boolean,
        val powerState: String,
        val brightnessPct: Int?,
        val totalPowerW: Double?,
        val summary: String,
        val metrics: List<PhoneSmartMetric>,
        val quickSlider: PhoneQuickSlider?,
        val quickSelect: PhoneQuickSelect?,
        val ports: List<PhoneSmartPort>,
    )
    data class PhoneChatItem(
        val isUser: Boolean,
        val who: String,
        val text: String,
        val stickerFile: String = "",
        val stickerMeaning: String = "",
    )
    data class PhoneStickerItem(
        val md5: String,
        val file: String,
        val meaning: String,
        val emotion: String,
        val size: Int,
    )
    data class PhoneDailyReport(
        val periodKey: String,
        val title: String,
        val moodLabel: String,
        val moodScore: Double,
        val todosDone: Int,
        val todosOverdue: Int,
        val screenTotalMin: Int,
        val phoneScreenMin: Int?,
        val sleepMin: Int?,
        val summaryText: String,
        val personaNote: String,
        val highlights: List<String>,
        val isLivePreview: Boolean,
        val syncedAt: Long,
    )
    data class PhoneSmartWatchItem(
        val id: String,
        val kind: String,
        val title: String,
        val state: String,
        val detail: String,
        val latestAlert: String,
        val latestAlertAt: Long,
    )

    companion object {
        private const val TAG = "Partita"
        private const val CHANNEL = "link"
        private const val NOTE_ID = 1
        const val ACTION_CALENDAR_REFRESH = "calendar_refresh"
        const val ACTION_KICK = "kick"
        const val ACTION_RECONNECT = "reconnect"
        const val ACTION_NOTES_SYNC = "notes_sync"
        const val ACTION_ZONE_OVERRIDE = "zone_override"
        @Volatile var notesVersion = 0
        const val ACTION_MIC_ON = "mic_on"
        const val ACTION_MIC_OFF = "mic_off"
        const val ACTION_TALK_ON = "talk_on"
        const val ACTION_TALK_OFF = "talk_off"
        @Volatile var talkOn = false
        val talkLines = java.util.Collections.synchronizedList(mutableListOf<String>())
        val chatItems = java.util.Collections.synchronizedList(mutableListOf<PhoneChatItem>())
        @Volatile var talkVersion = 0
        @Volatile var talkNote = ""
        @Volatile var stickerPack: List<PhoneStickerItem> = emptyList()
        @Volatile var stickerVersion = 0
        private val requestedStickers = java.util.Collections.synchronizedSet(mutableSetOf<String>())

        fun stickerCacheFile(ctx: Context, file: String): File {
            val dir = File(ctx.cacheDir, "partita_stickers").apply { mkdirs() }
            val safe = file.replace(Regex("[^a-zA-Z0-9._-]"), "_").ifBlank { "sticker.gif" }
            return File(dir, safe)
        }
        const val ACTION_WAKE_ON = "wake_on"
        const val EXTRA_INTERNAL_NONCE = "partita_internal_nonce"
        val INTENT_NONCE: String = java.util.UUID.randomUUID().toString()

        const val ACTION_WAKE_OFF = "wake_off"
        const val ACTION_WAKE_ENROLL = "wake_enroll"
        const val ACTION_OFFLINE_SPEAKER_SYNC = "offline_speaker_sync"
        @Volatile var wakeOn = false
        @Volatile var wakeNote = ""
        @Volatile var wakeVersion = 0
        @Volatile var offlineSpeakerSyncing = false
        @Volatile var offlineSpeakerNote = ""
        @Volatile private var offlineSpeakerAutoTried = false
        @Volatile var micLevel = 0
        @Volatile var micFloor = 0

        const val ACTION_LIVE_ON = "live_on"
        const val ACTION_LIVE_OFF = "live_off"
        @Volatile var liveOn = false
        @Volatile var liveNote = ""
        @Volatile var liveQ = ""
        @Volatile var liveA = ""
        @Volatile var answerHistory: List<String> = emptyList()
            private set
        private const val LIVE_CHANNEL = "live"
        private const val LIVE_NOTE_ID = 3

        fun micWanted(ctx: Context) = ctx.getSharedPreferences("mic", Context.MODE_PRIVATE).getBoolean("want", false)
        private fun setMicWanted(ctx: Context, on: Boolean) = ctx.getSharedPreferences("mic", Context.MODE_PRIVATE).edit().putBoolean("want", on).apply()
        @Volatile var micOn = false
        @Volatile var micNote = ""

        const val ACTION_COMPANION_ON = "companion_on"
        const val ACTION_COMPANION_OFF = "companion_off"
        fun companionWanted(ctx: Context) = ctx.getSharedPreferences("companion", Context.MODE_PRIVATE).getBoolean("want", false)
        private fun setCompanionWanted(ctx: Context, on: Boolean) = ctx.getSharedPreferences("companion", Context.MODE_PRIVATE).edit().putBoolean("want", on).apply()
        @Volatile var companionOn = false
        @Volatile var companionNote = ""
        @Volatile var companionBanter = ""
        @Volatile var companionBanterAngle = ""
        @Volatile var companionBanterAt = 0L
        @Volatile var companionVersion = 0
        private const val COMPANION_CHANNEL = "companion_banter"
        private const val COMPANION_NOTE_ID = 5

        @Volatile var asks: JSONObject? = null
        @Volatile var asksVersion = 0
        @Volatile var answerNote = ""
        @Volatile var pendingCamId = ""
        @Volatile var pendingCamGoal = ""
        @Volatile var pendingCamPrompt = ""
        @Volatile var pendingCamAuto = false
        @Volatile var camReqVersion = 0
        @Volatile var appForeground = false
        data class AmbientNoteRecord(
            val title: String,
            val summary: String,
            val text: String,
            val at: Long,
            val mandatory: Boolean,
        )
        @Volatile var ambientPullId = ""
        @Volatile var ambientPullScene = "auto"
        @Volatile var ambientPullCue = ""
        @Volatile var ambientPullTrigger = "speech_cue"
        @Volatile var ambientPullVersion = 0
        @Volatile var ambientNoteTitle = ""
        @Volatile var ambientNoteSummary = ""
        @Volatile var ambientNoteText = ""
        @Volatile var ambientNoteAt = 0L
        @Volatile var ambientNoteMandatory = false
        @Volatile var ambientNoteVersion = 0
        @Volatile var weatherTempC: Double? = null
        @Volatile var weatherLowC: Double? = null
        @Volatile var weatherHighC: Double? = null
        @Volatile var weatherCode = ""
        @Volatile var weatherLabel = ""
        @Volatile var weatherUpdatedAt = 0L
        @Volatile var weatherVersion = 0
        val ambientNoteHistory = java.util.concurrent.CopyOnWriteArrayList<AmbientNoteRecord>()
        @Volatile var brainScene = ""
        @Volatile var brainPcSuppress = ""
        @Volatile var brainSceneVersion = 0
        @Volatile var myProfileCardState: JSONObject? = null
        @Volatile var myProfileCardPublished: JSONObject? = null
        @Volatile var profileCardPreview: JSONObject? = null
        @Volatile var profileCardImportResult: JSONObject? = null
        @Volatile var profileCardVersion = 0
        @Volatile var onProfileCardChanged: (() -> Unit)? = null

        data class ScanPageFeedback(
            val batchId: String,
            val pageIndex: Int,
            val ok: Boolean,
            val status: String,
            val issue: String,
            val blurScore: Int,
            val previewB64: String,
            val at: Long,
        )
        @Volatile var scanPromptActive = false
        @Volatile var scanPromptBatchId = ""
        @Volatile var scanPromptQuestId = ""
        @Volatile var scanPromptAskId = 0
        @Volatile var scanPromptTitle = ""
        @Volatile var scanPromptSpec = ""
        @Volatile var scanPromptWindowSec = 90
        @Volatile var scanDoneSummary = ""
        @Volatile var scanReviewBatchId = ""
        @Volatile var scanVersion = 0
        val scanFeedbacks = java.util.concurrent.ConcurrentHashMap<String, ScanPageFeedback>()
        const val ACTION_SCAN_CONFIRM = "scan_confirm"
        private const val SCAN_NOTE_ID = 6
        private const val SCAN_REVIEW_NOTE_ID = 9
        private const val AMBIENT_CHANNEL = "ambient_vision"
        private const val AMBIENT_NOTE_ID = 4
        @Volatile var arAvatarId = ""
        @Volatile var arAvatarLabel = ""
        @Volatile var arAvatarKind = ""
        @Volatile var arAvatarBodyForm = "humanoid"
        @Volatile var arAvatarHash = ""
        @Volatile var arAvatarTargetHash = ""
        @Volatile var arAvatarEmotion = "neutral"
        @Volatile var arAvatarMoodLabel = "平静"
        @Volatile var arAvatarLifeSpot = ""
        @Volatile var arAvatarLifeActivity = ""
        @Volatile var arAvatarReactionText = ""
        @Volatile var arAvatarReactionAt = 0L
        @Volatile var arAvatarStates: List<String> = emptyList()
        @Volatile var arAvatarVersion = 0
        @Volatile var arReactionVersion = 0
        @Volatile private var lastArSyncReqAt = 0L

        fun arAvatarDir(ctx: Context): File = File(ctx.filesDir, "ar_avatar").apply { mkdirs() }
        fun arAvatarMetaFile(ctx: Context): File = File(arAvatarDir(ctx), "meta.json")
        fun arAvatarStateFile(ctx: Context, state: String): File {
            val safe = state.lowercase().replace(Regex("[^a-z0-9_-]"), "").ifEmpty { "idle" }
            return File(arAvatarDir(ctx), "$safe.img")
        }
        fun clearCachedArAvatarImages(ctx: Context) {
            try {
                arAvatarDir(ctx).listFiles()?.forEach { f ->
                    if (f.isFile && (f.name.endsWith(".img") || f.name.endsWith(".img.tmp"))) {
                        f.delete()
                    }
                }
            } catch (_: Throwable) {}
        }
        private fun saveArAvatarMetaLocked(ctx: Context) {
            try {
                val meta = JSONObject()
                    .put("avatarId", arAvatarId)
                    .put("label", arAvatarLabel)
                    .put("kind", arAvatarKind)
                    .put("bodyForm", arAvatarBodyForm)
                    .put("versionHash", arAvatarHash)
                    .put("states", org.json.JSONArray(arAvatarStates))
                val target = arAvatarMetaFile(ctx)
                val tmp = File(target.parentFile, "meta.json.tmp")
                tmp.writeText(meta.toString())
                if (!tmp.renameTo(target)) {
                    target.writeText(meta.toString())
                    tmp.delete()
                }
            } catch (_: Throwable) {}
        }
        fun cachedArAvatarStates(ctx: Context): List<String> {
            return try {
                arAvatarDir(ctx).listFiles()
                    ?.filter { it.isFile && it.name.endsWith(".img") && it.length() > 32L }
                    ?.map { it.name.removeSuffix(".img") }
                    ?: emptyList()
            } catch (_: Throwable) {
                emptyList()
            }
        }
        fun loadCachedArAvatarMeta(ctx: Context) {
            try {
                val f = arAvatarMetaFile(ctx)
                if (!f.exists()) return
                val j = JSONObject(f.readText())
                arAvatarId = j.optString("avatarId")
                arAvatarLabel = j.optString("label")
                arAvatarKind = j.optString("kind")
                arAvatarBodyForm = j.optString("bodyForm").ifBlank { "humanoid" }
                arAvatarHash = j.optString("versionHash")
                if (arAvatarTargetHash.isEmpty()) arAvatarTargetHash = arAvatarHash
                val arr = j.optJSONArray("states")
                val list = ArrayList<String>()
                if (arr != null) for (i in 0 until arr.length()) list.add(arr.optString(i))
                arAvatarStates = list.filter { it.isNotEmpty() }
            } catch (_: Throwable) {}
        }

        fun requestArAvatarSync(ctx: Context, force: Boolean = false): Boolean {
            if (arAvatarHash.isEmpty()) loadCachedArAvatarMeta(ctx)
            val l = instance?.link ?: return false
            if (!l.online) return false
            val now = System.currentTimeMillis()
            if (!force && now - lastArSyncReqAt < 12_000L) return true
            lastArSyncReqAt = now
            val have = if (force) emptyList() else cachedArAvatarStates(ctx)
            val hasPrimaryFile = have.contains("idle") || have.contains("default") || have.contains("neutral")
            val hashToSend = if (!force && hasPrimaryFile) arAvatarHash else ""
            if (cloudCore) {
                val req = JSONObject()
                    .put("type", "sync_dashboard")
                    .put("arForce", force)
                    .put("arAvatarHash", hashToSend)
                    .put("arHaveStates", org.json.JSONArray(have))
                return l.send(req)
            }
            val req = JSONObject()
                .put("type", "ar_avatar_sync_request")
                .put("currentHash", hashToSend)
            if (have.isNotEmpty()) req.put("haveStates", org.json.JSONArray(have))
            return l.send(req)
        }

        fun sendArPoke(): Boolean {
            val l = instance?.link ?: return false
            if (!l.online) return false
            return l.send(JSONObject().put("type", "ar_poke").put("at", System.currentTimeMillis()))
        }

        fun requestMyProfileCard(): Boolean {
            val l = instance?.link ?: return false
            if (!l.online) return false
            return l.send(JSONObject().put("type", "get_my_profile_card"))
        }

        fun saveMyProfileCard(payload: JSONObject): Boolean {
            val l = instance?.link ?: return false
            if (!l.online) return false
            payload.put("type", "save_my_profile_card")
            return l.send(payload)
        }

        fun setMyProfileCardMedia(kind: String, base64: String? = null, clear: Boolean = false): Boolean {
            val l = instance?.link ?: return false
            if (!l.online) return false
            val req = JSONObject().put("type", "set_my_profile_card_media").put("kind", kind)
            if (clear) req.put("clear", true)
            else if (!base64.isNullOrBlank()) req.put("dataBase64", base64)
            return l.send(req)
        }

        fun publishMyProfileCard(): Boolean {
            val l = instance?.link ?: return false
            if (!l.online) return false
            return l.send(JSONObject().put("type", "publish_my_profile_card"))
        }

        fun previewProfileCard(raw: String): Boolean {
            val l = instance?.link ?: return false
            if (!l.online) return false
            profileCardPreview = null
            profileCardImportResult = null
            return l.send(JSONObject().put("type", "preview_profile_card").put("raw", raw.trim()))
        }

        fun importProfileCard(raw: String, targetPersonId: Int? = null, label: String? = null): Boolean {
            val l = instance?.link ?: return false
            if (!l.online) return false
            val req = JSONObject().put("type", "import_profile_card").put("raw", raw.trim())
            if (targetPersonId != null && targetPersonId > 0) req.put("targetPersonId", targetPersonId)
            if (!label.isNullOrBlank()) req.put("label", label.trim())
            return l.send(req)
        }

        fun clearPendingCameraRequest() {
            pendingCamId = ""
            pendingCamGoal = ""
            pendingCamPrompt = ""
            pendingCamAuto = false
            camReqVersion++
            try {
                instance?.getSystemService(NotificationManager::class.java)?.cancel(99)
            } catch (_: Exception) { }
        }
        @Volatile private var instance: PhoneService? = null

        fun isRunning(): Boolean = instance != null

        fun answer(j: JSONObject): Boolean = instance?.link?.send(j) ?: false
        fun sendChatText(text: String): Boolean = sendChatTextWithImage(text, null)

        fun sendChatTextWithImage(text: String, jpeg: ByteArray?, imageLabel: String = "AR实景底图"): Boolean {
            val s = instance ?: return false
            val clean = text.trim().take(1000)
            if (clean.isEmpty()) return false
            val l = s.link
            if (l == null || !l.online) return false
            val withImg = jpeg != null && jpeg.size in 33..(850 * 1024) && !privacy
            synchronized(s.chatLock) { s.replyBuf.setLength(0) }
            s.addTalkLine(if (withImg) "你：[带实景] $clean" else "你：$clean")
            talkNote = if (withImg) "已连同当前实景发给她，等待回复…" else "等待桌宠回复（静音）…"
            talkVersion++
            if (withImg && cloudCore && !pcOnline) {
                val head = JSONObject()
                    .put("type", "camera_look")
                    .put("mime", "image/jpeg")
                    .put("prompt", "[AR] ${clean.take(220)}")
                    .put("at", System.currentTimeMillis())
                return l.send(head, jpeg!!)
            }
            val head = JSONObject()
                .put("type", "chat_text")
                .put("text", clean)
                .put("at", System.currentTimeMillis())
            return if (withImg) {
                head.put("imageMime", "image/jpeg")
                head.put("imageLabel", imageLabel.take(32))
                l.send(head, jpeg!!)
            } else {
                l.send(head)
            }
        }

        fun sendChatSticker(file: String, meaning: String = ""): Boolean {
            val s = instance ?: return false
            val cleanFile = file.trim()
            if (cleanFile.isEmpty()) return false
            val l = s.link
            if (l == null || !l.online) return false
            synchronized(s.chatLock) { s.replyBuf.setLength(0) }
            s.addChatItem(PhoneChatItem(isUser = true, who = "你", text = "", stickerFile = cleanFile, stickerMeaning = meaning))
            talkNote = "等待桌宠回复（静音）…"
            talkVersion++
            return l.send(
                JSONObject()
                    .put("type", "chat_sticker")
                    .put("file", cleanFile)
                    .put("meaning", meaning.take(80))
                    .put("at", System.currentTimeMillis()),
            )
        }

        fun requestStickerPack(): Boolean {
            val l = instance?.link ?: return false
            if (!l.online) return false
            return l.send(JSONObject().put("type", "sticker_pack_request"))
        }

        fun requestStickerAsset(file: String): Boolean {
            val clean = file.trim()
            if (clean.isEmpty()) return false
            val l = instance?.link ?: return false
            if (!l.online) return false
            if (!requestedStickers.add(clean)) return false
            return l.send(JSONObject().put("type", "sticker_asset_request").put("file", clean))
        }

        fun sendCameraLook(jpeg: ByteArray, prompt: String = ""): Boolean {
            val s = instance ?: return false
            if (privacy || jpeg.isEmpty() || jpeg.size > 700 * 1024) return false
            val l = s.link
            if (l == null || !l.online) return false
            val cleanPrompt = prompt.trim().take(240)
            synchronized(s.chatLock) { s.replyBuf.setLength(0) }
            s.addTalkLine(if (cleanPrompt.isNotEmpty()) "你：[手机镜头] $cleanPrompt" else "你：[手机镜头] 给桌宠看一眼")
            talkNote = if (cloudCore && !pcOnline) "正在给云端看这一帧…" else "正在给桌宠看这一帧（单帧不留底）…"
            talkVersion++
            val head = JSONObject()
                .put("type", "camera_look")
                .put("mime", "image/jpeg")
                .put("at", System.currentTimeMillis())
            if (cleanPrompt.isNotEmpty()) head.put("prompt", cleanPrompt)
            return l.send(head, jpeg)
        }

        fun sendAmbientCameraState(active: Boolean, scene: String): Boolean {
            val s = instance ?: return false
            val l = s.link
            if (l == null || !l.online) return false
            return l.send(
                JSONObject()
                    .put("type", "camera_ambient_state")
                    .put("active", active && !privacy)
                    .put("scene", scene)
                    .put("at", System.currentTimeMillis()),
            )
        }

        fun sendAmbientCameraFrame(
            jpeg: ByteArray,
            trigger: String,
            scene: String,
            mandatory: Boolean = false,
            cueText: String = "",
            sensorSource: String = "phone_imu",
        ): Boolean {
            val s = instance ?: return false
            if (privacy || jpeg.isEmpty() || jpeg.size > 700 * 1024) return false
            val l = s.link
            if (l == null || !l.online) return false
            val head = JSONObject()
                .put("type", "camera_ambient_frame")
                .put("mime", "image/jpeg")
                .put("trigger", trigger)
                .put("scene", scene)
                .put("mandatory", mandatory)
                .put("sensorSource", sensorSource)
                .put("at", System.currentTimeMillis())
            if (cueText.isNotBlank()) head.put("cueText", cueText.trim().take(140))
            return l.send(head, jpeg)
        }

        fun sendScanPage(
            batchId: String,
            pageIndex: Int,
            jpeg: ByteArray,
            corners: List<ScanCorner> = emptyList(),
            questId: String = "",
            askId: Int = 0,
            mode: String = "enhance",
        ): Boolean {
            val s = instance ?: return false
            if (privacy || jpeg.isEmpty() || jpeg.size > 900 * 1024) return false
            val l = s.link
            if (l == null || !l.online) return false
            val head = JSONObject()
                .put("type", "scan_page")
                .put("batchId", batchId)
                .put("pageIndex", pageIndex)
                .put("mime", "image/jpeg")
                .put("mode", mode)
                .put("at", System.currentTimeMillis())
            if (questId.isNotEmpty()) head.put("questId", questId)
            if (askId > 0) head.put("askId", askId)
            if (corners.size == 4) {
                val arr = org.json.JSONArray()
                for (c in corners) arr.put(JSONObject().put("x", c.x.toDouble()).put("y", c.y.toDouble()))
                head.put("corners", arr)
            }
            return l.send(head, jpeg)
        }

        fun sendScanBatchAction(
            batchId: String,
            action: String,
            pageIndex: Int = 0,
            mergePdf: Boolean = true,
            questId: String = "",
            askId: Int = 0,
        ): Boolean {
            val s = instance ?: return false
            val l = s.link
            if (l == null || !l.online || (cloudCore && !pcOnline)) return false
            val head = JSONObject()
                .put("type", "scan_batch_act")
                .put("batchId", batchId)
                .put("action", action)
                .put("mergePdf", mergePdf)
                .put("at", System.currentTimeMillis())
            if (pageIndex > 0) head.put("pageIndex", pageIndex)
            if (questId.isNotEmpty()) head.put("questId", questId)
            if (askId > 0) head.put("askId", askId)
            return l.send(head)
        }
        @Volatile var todos: List<PhoneTodoItem> = emptyList()
        @Volatile var todosVersion = 0
        @Volatile var todosSyncSeq = 0
        @Volatile var lastTodosSyncAt = 0L
        @Volatile var smartDevices: List<PhoneSmartDevice> = emptyList()
        @Volatile var smartHomeVersion = 0
        @Volatile var smartHomeSyncSeq = 0
        @Volatile var dailyReport: PhoneDailyReport? = null
        @Volatile var dailyReportVersion = 0
        @Volatile var smartWatches: List<PhoneSmartWatchItem> = emptyList()
        @Volatile var smartWatchVersion = 0
        @Volatile var onUiDirty: (() -> Unit)? = null

        fun sendSmartWatchAction(op: String, id: String = ""): Boolean {
            val s = instance ?: return false
            val l = s.link
            if (l == null || !l.online) return false
            val head = JSONObject().put("type", "smart_watch_action").put("op", op)
            if (id.isNotBlank()) head.put("id", id)
            val sent = l.send(head)
            if (sent && op == "stop" && id.isNotBlank()) {
                smartWatches = smartWatches.filterNot { it.id == id }
                smartWatchVersion++
                notifyUiDirty()
            }
            return sent
        }

        private fun notifyUiDirty() {
            val s = instance ?: return
            s.main.post { onUiDirty?.invoke() }
        }

        fun sendTodoAction(op: String, id: Int = 0, what: String = "", dueAt: String = ""): Boolean {
            val s = instance ?: return false
            val l = s.link
            if (l == null || !l.online) return false
            val head = JSONObject().put("type", "todo_action").put("op", op)
            if (id > 0) head.put("id", id)
            if (what.isNotBlank()) head.put("what", what.trim())
            if (dueAt.isNotBlank()) head.put("dueAt", dueAt.trim())
            val sent = l.send(head)
            if (sent && id > 0 && (op == "done" || op == "drop")) {
                todos = todos.filterNot { it.id == id }
                todosVersion++
                TodayOverviewWidgetProvider.refreshAll(s)
            }
            return sent
        }

        fun sendSmartHomeAct(
            deviceKey: String,
            action: String,
            brightnessPct: Int? = null,
            entityId: String? = null,
            value: Double? = null,
            option: String? = null,
        ): Boolean {
            val s = instance ?: return false
            val l = s.link
            if (l == null || !l.online) return false
            val head = JSONObject()
                .put("type", "smarthome_act")
                .put("deviceKey", deviceKey)
                .put("action", action)
            if (brightnessPct != null) head.put("brightnessPct", brightnessPct)
            if (!entityId.isNullOrBlank()) head.put("entityId", entityId)
            if (value != null) head.put("value", value)
            if (!option.isNullOrBlank()) head.put("option", option)
            return l.send(head)
        }

        fun requestDashboardSync(): Boolean {
            val s = instance ?: return false
            val l = s.link
            if (l == null || !l.online) return false
            return l.send(JSONObject().put("type", "sync_dashboard"))
        }

        private const val ASKS_CHANNEL = "asks"
        private const val ASKS_NOTE_ID = 2

        @Volatile var status: String = "没启动"
        @Volatile var linkOnline = false
        @Volatile var manualPrivacy = false
        @Volatile var zonePrivacy = false
        @Volatile var zonePlaceId = ""
        @Volatile var zonePlaceName = ""
        @Volatile var zoneVersion = 0
        val privacy: Boolean get() = manualPrivacy || zonePrivacy

        fun evaluateAutoPrivacyLocation(loc: android.location.Location) {
            instance?.evaluateAutoPrivacy(loc.latitude, loc.longitude, loc.accuracy)
        }
        @Volatile var cloudCore = false
        @Volatile var pcOnline = true
        @Volatile var cloudImage = false
        @Volatile var lastSent: String = ""
        @Volatile var running = false

        fun start(ctx: Context, action: String? = null) {
            val i = Intent(ctx, PhoneService::class.java).setAction(action)
            ctx.startForegroundService(i)
        }

        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, PhoneService::class.java)) }

        fun pokeSender(ctx: Context) {
            val s = instance
            if (s != null) { s.poke(); return }
            try { if (Pairing.load(ctx) != null) start(ctx) } catch (e: Exception) { DebugLog.i("服务：后台拉不起来，等打开 App") }
        }
        private const val NOTICE_CHANNEL = "notice"
        private const val TIMED_CHANNEL = "timed"
        private const val NOTICE_NOTE_BASE = 100
    }

    private lateinit var outbox: Outbox
    @Volatile private var link: Link? = null
    private var sender: Thread? = null
    @Volatile private var alive = false
    private val wake = Object()
    private val acks = LinkedBlockingQueue<JSONObject>()
    private val journalAcks = LinkedBlockingQueue<JSONObject>()
    private lateinit var pcJournal: PcJournal
    private val main = Handler(Looper.getMainLooper())
    private var netCb: ConnectivityManager.NetworkCallback? = null
    private var wifiCb: ConnectivityManager.NetworkCallback? = null
    private var shots: ScreenshotWatcher? = null
    private var callRecs: CallRecordWatcher? = null
    @Volatile private var inCallMode = false
    private var audioModeCb: Any? = null
    @Volatile private var mic: MicRecorder? = null
    private var where: LocationReporter? = null
    private var usage: UsageReporter? = null
    private var steps: StepReporter? = null

    private fun nightQuietNow(): Boolean {
        val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        if (hour in 14..22) return false
        val pm = getSystemService(POWER_SERVICE) as android.os.PowerManager
        if (pm.isInteractive) return false
        val s = steps
        val stillMs = if (s != null && s.active && s.lastStepAt > 0) System.currentTimeMillis() - s.lastStepAt else -1L
        if (hour in 9..13) return stillMs >= 45 * 60_000L
        if (stillMs in 0 until 20 * 60_000L) return false
        return true
    }
    private var bluetooth: BluetoothReporter? = null
    private var health: HealthReporter? = null
    private val readingCalendar = AtomicBoolean()
    private val writingCalendar = AtomicBoolean()
    private val noticeDedupLock = Any()
    private val autoPrivacyLock = Any()
    private val autoPrivacyEngine = AutoPrivacyEngine()
    private val zoneRecheck = object : Runnable {
        override fun run() {
            if (!alive) return
            val needCheck = synchronized(autoPrivacyLock) {
                autoPrivacyEngine.zoneActive || autoPrivacyEngine.suppressedPlaceId.isNotEmpty()
            }
            if (needCheck) {
                val loc = where?.latestKnownForZone()
                evaluateAutoPrivacy(loc?.latitude, loc?.longitude, loc?.accuracy)
                main.postDelayed(this, 2 * 60_000L)
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val journalFile = File(filesDir, "pc_journal.json")
        val legacyJournal = File(filesDir, "outbox/pc_journal.json")
        if (legacyJournal.exists()) {
            try {
                if (!journalFile.exists()) {
                    if (!legacyJournal.renameTo(journalFile)) {
                        legacyJournal.copyTo(journalFile, overwrite = true)
                        legacyJournal.delete()
                    }
                } else {
                    legacyJournal.delete()
                }
            } catch (_: Exception) { }
        }
        pcJournal = PcJournal(journalFile)
        outbox = Outbox(this) { ev ->
            if (!privacy && (!pcOnline || link?.online != true)) {
                when (ev.optString("type")) {
                    "where" -> pcJournal.recordWhere(ev, "phone")
                    "steps" -> pcJournal.recordSteps(
                        ev.optInt("delta", 0),
                        ev.optLong("sinceMs", System.currentTimeMillis()),
                        ev.optLong("atMs", System.currentTimeMillis()),
                        "phone",
                    )
                }
            }
        }
        outbox.sweepStaleTemps()
        DebugLog.init(this)
        DebugLog.i("服务：起来了")
        val cachedPlaces = AutoPrivacyStore.load(this)
        synchronized(autoPrivacyLock) {
            autoPrivacyEngine.setPlaces(cachedPlaces, System.currentTimeMillis())
        }
        main.postDelayed(heartbeat, 60_000)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "跟桌宠的连接", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(ASKS_CHANNEL, "桌宠等你点头", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(LIVE_CHANNEL, "实时答题", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(AMBIENT_CHANNEL, "眼镜预演静默识别", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(COMPANION_CHANNEL, "随身悄悄吐槽", NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(NOTICE_CHANNEL, "桌宠提醒", NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(TIMED_CHANNEL, "到点提醒", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "待办快到时间了（电脑关着也会提醒）"
            enableVibration(true)
        })
        instance = this
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            goForeground()
        } catch (e: SecurityException) {
            Log.w(TAG, "前台服务带麦启动受限，先降级无麦模式", e)
            try { goForeground(withMic = false) } catch (_: IllegalStateException) { }
        } catch (e: IllegalStateException) {
            Log.w(TAG, "后台启动前台服务受限，稍后重试", e)
        }
        if (link == null) begin()
        when (intent?.action) {
            ACTION_KICK -> { shots?.start(); callRecs?.start(); where?.start(); usage?.start(); steps?.start(); bluetooth?.start(); health?.start(); flushNotes(); poke() }
            ACTION_RECONNECT -> { link?.reconnect(); poke() }
            ACTION_NOTES_SYNC -> flushNotes()
            ACTION_ZONE_OVERRIDE -> overrideZonePrivacyLocally(placeId = null, tellBrain = true)
            ACTION_CALENDAR_REFRESH -> link?.send(JSONObject().put("type", "calendar_changed"))
            ACTION_MIC_ON -> micOn()
            ACTION_MIC_OFF -> micOff()
            ACTION_COMPANION_ON -> companionOn()
            ACTION_COMPANION_OFF -> companionOff()
            ACTION_TALK_ON -> talkStart()
            ACTION_TALK_OFF -> talkStop("你点了结束", tellBrain = true)
            ACTION_WAKE_ON -> wakeOn()
            ACTION_WAKE_OFF -> wakeOff()
            ACTION_WAKE_ENROLL -> enrollStart()
            ACTION_OFFLINE_SPEAKER_SYNC -> syncOfflineSpeakerFromPc(manual = true)
            ACTION_LIVE_ON -> liveAsk(true)
            ACTION_LIVE_OFF -> liveAsk(false)
            ACTION_SCAN_CONFIRM -> {
                val bid = intent.getStringExtra("batchId") ?: scanReviewBatchId
                if (bid.isNotBlank()) {
                    sendScanBatchAction(bid, "confirm")
                    scanReviewBatchId = ""
                    getSystemService(NotificationManager::class.java).cancel(SCAN_REVIEW_NOTE_ID)
                    main.post { android.widget.Toast.makeText(this, "已确认整理结果，大脑立刻接着做下一步", android.widget.Toast.LENGTH_SHORT).show() }
                }
            }
        }
        return START_STICKY
    }

    private fun begin() {
        val pair = Pairing.load(this)
        if (pair == null) { setStatus("还没配对"); stopSelf(); return }
        running = true
        alive = true
        shots = ScreenshotWatcher(this, outbox) { poke(); setStatus(status) }
        callRecs = CallRecordWatcher(this, outbox) { poke(); setStatus(status) }
        registerCallModeMonitor()
        where = LocationReporter(this, outbox) { poke() }
        usage = UsageReporter(this) { msg -> link?.send(msg) ?: false }
        steps = StepReporter(this, outbox) { poke() }
        bluetooth = BluetoothReporter(this) { msg ->
            if (!privacy && (!pcOnline || link?.online != true)) pcJournal.recordBluetooth(msg, "phone")
            link?.send(msg) ?: false
        }
        health = HealthReporter(this) { msg ->
            if (!privacy && (!pcOnline || link?.online != true)) pcJournal.recordHealth(msg, "phone")
            link?.send(msg) ?: false
        }
        link = Link(this, pair, object : Link.Events {
            override fun onState(text: String) {
                val prevOnline = linkOnline
                linkOnline = link?.online == true
                if (text != status) DebugLog.i("连接：$text")
                setStatus(text)
                if (linkOnline != prevOnline) TodayOverviewWidgetProvider.refreshAll(this@PhoneService)
            }
            override fun onWelcome(privacy: Boolean, cloudCore: Boolean, pcOnline: Boolean) {
                linkOnline = true
                PhoneService.manualPrivacy = privacy
                PhoneService.cloudCore = cloudCore
                PhoneService.pcOnline = pcOnline
                requestedStickers.clear()
                applyPrivacyEffects(manualTurnedOn = privacy)
                if (zonePrivacy) {
                    sendZonePrivacyState(true, zonePlaceId, "enter", System.currentTimeMillis())
                }
                usage?.resend(); bluetooth?.resend(); health?.kick(); flushNotes(); requestNoteSync(); poke()
                TodayOverviewWidgetProvider.refreshAll(this@PhoneService)
                if (!cloudCore && !privacy && !offlineSpeakerAutoTried && !OfflineSpeakerVerifier.isReady(this@PhoneService)) {
                    offlineSpeakerAutoTried = true
                    syncOfflineSpeakerFromPc(manual = false)
                }
            }
            override fun onTimedNotice(head: JSONObject) { timedNotice(head) }
            override fun onMessage(head: JSONObject, body: ByteArray) {
                when (head.optString("type")) {
                    "talk_state" -> when (head.optString("state")) {
                        "listening" -> {
                            if (head.optBoolean("confirmed")) { DebugLog.i("唤醒词：电脑核过了，是你"); main.post { talkUnconfirmed = false; mic?.stop(); ding() } }
                            talkNote = "在听，说吧"; talkVersion++
                        }
                        "no_pet" -> main.post {
                            if (talkOn) talkStop("电脑上的桌宠没开", tellBrain = false)
                            else { talkNote = "电脑上的桌宠没开"; talkVersion++ }
                        }
                        "off" -> {
                            val why = head.optString("why").ifEmpty { "结束了" }
                            DebugLog.i("说话：电脑说结束（$why）")
                            if (head.optBoolean("afterPlay") && talk != null) main.post { talk?.finishThenStop { talkStop(why, tellBrain = false) } }
                            else main.post { talkStop(why, tellBrain = false) }
                        }
                    }
                    "talk_heard" -> { talk?.heard(); addTalkLine("${head.optString("who").ifEmpty { "你" }}：${head.optString("text")}") }
                    "talk_text" -> {
                        talk?.touch()
                        val done = head.optBoolean("done")
                        val chunk = head.optString("text")
                        val finishedText = synchronized(chatLock) {
                            replyBuf.append(chunk)
                            if (done) {
                                val t = replyBuf.toString().trim()
                                replyBuf.setLength(0)
                                t
                            } else null
                        }
                        if (done) {
                            if (!talkOn) talkNote = ""
                            if (!finishedText.isNullOrEmpty()) addTalkLine("它：$finishedText") else talkVersion++
                        }
                    }
                    "talk_audio" -> talk?.play(body)
                    "talk_sticker" -> {
                        val file = head.optString("file").ifEmpty { "pet_${System.currentTimeMillis()}.gif" }
                        val meaning = head.optString("meaning")
                        if (body.isNotEmpty()) {
                            try {
                                stickerCacheFile(this@PhoneService, file).writeBytes(body)
                                requestedStickers.remove(file)
                            } catch (_: Throwable) {}
                        }
                        addChatItem(PhoneChatItem(isUser = false, who = "它", text = "", stickerFile = file, stickerMeaning = meaning))
                    }
                    "sticker_pack" -> {
                        val arr = head.optJSONArray("items")
                        val list = ArrayList<PhoneStickerItem>()
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val o = arr.optJSONObject(i) ?: continue
                                val f = o.optString("file")
                                if (f.isEmpty()) continue
                                list.add(
                                    PhoneStickerItem(
                                        md5 = o.optString("md5"),
                                        file = f,
                                        meaning = o.optString("meaning"),
                                        emotion = o.optString("emotion"),
                                        size = o.optInt("size", 0),
                                    ),
                                )
                            }
                        }
                        stickerPack = list
                        stickerVersion++
                    }
                    "sticker_asset" -> {
                        val file = head.optString("file")
                        if (file.isNotEmpty() && body.isNotEmpty()) {
                            try {
                                stickerCacheFile(this@PhoneService, file).writeBytes(body)
                            } catch (_: Throwable) {}
                            requestedStickers.remove(file)
                            stickerVersion++
                            val hasInChat = synchronized(chatLock) { chatItems.any { it.stickerFile == file } }
                            if (hasInChat) talkVersion++
                        }
                    }
                    "ar_avatar_meta" -> {
                        val id = head.optString("avatarId")
                        val label = head.optString("label").ifEmpty { "Partita" }
                        val kind = head.optString("kind").ifEmpty { "live2d" }
                        val bodyForm = head.optString("bodyForm").ifEmpty { "humanoid" }
                        val hash = head.optString("versionHash")
                        val arr = head.optJSONArray("states")
                        val states = ArrayList<String>()
                        if (arr != null) for (i in 0 until arr.length()) {
                            val sName = arr.optString(i).trim()
                            if (sName.isNotEmpty()) states.add(sName)
                        }
                        val pushing = head.optBoolean("pushingAssets", false)
                        val upToDate = head.optBoolean("upToDate", false)
                        val idChanged = id.isNotEmpty() && arAvatarId.isNotEmpty() && id != arAvatarId
                        val hashChanged = hash.isNotEmpty() && hash != arAvatarHash
                        arAvatarId = id
                        arAvatarLabel = label
                        arAvatarKind = kind
                        arAvatarBodyForm = bodyForm
                        arAvatarStates = states
                        arAvatarEmotion = head.optString("emotion").ifEmpty { "neutral" }
                        arAvatarMoodLabel = head.optString("moodLabel").ifEmpty { "平静" }
                        arAvatarLifeSpot = head.optString("lifeSpot")
                        arAvatarLifeActivity = head.optString("lifeActivity")
                        if (hash.isNotEmpty()) arAvatarTargetHash = hash
                        if ((hashChanged || idChanged) && !upToDate) {
                            clearCachedArAvatarImages(this@PhoneService)
                            arAvatarHash = ""
                        } else if (upToDate && hash.isNotEmpty() && cachedArAvatarStates(this@PhoneService).isNotEmpty()) {
                            arAvatarHash = hash
                        }
                        saveArAvatarMetaLocked(this@PhoneService)
                        arAvatarVersion++
                        val cached = cachedArAvatarStates(this@PhoneService)
                        val missingPrimary = cached.isEmpty() ||
                            (!cached.contains("idle") && !cached.contains("default") && !cached.contains("neutral"))
                        if (!pushing && !upToDate && (hashChanged || idChanged || missingPrimary)) {
                            requestArAvatarSync(this@PhoneService, force = hashChanged || idChanged)
                        }
                    }
                    "ar_avatar_asset" -> {
                        val state = head.optString("state").ifEmpty { "idle" }
                        val assetHash = head.optString("versionHash")
                        if (assetHash.isNotEmpty() && arAvatarTargetHash.isNotEmpty() && assetHash != arAvatarTargetHash) {
                            DebugLog.i("原生 AR：丢弃过期版本立绘 state=$state")
                        } else if (body.isNotEmpty()) {
                            try {
                                val target = arAvatarStateFile(this@PhoneService, state)
                                val tmp = File(target.parentFile, "${target.name}.tmp")
                                tmp.writeBytes(body)
                                if (!tmp.renameTo(target)) {
                                    target.writeBytes(body)
                                    tmp.delete()
                                }
                                val commitHash = assetHash.ifEmpty { arAvatarTargetHash }
                                if (commitHash.isNotEmpty() && arAvatarHash != commitHash) {
                                    arAvatarHash = commitHash
                                    saveArAvatarMetaLocked(this@PhoneService)
                                }
                            } catch (_: Throwable) {}
                            arAvatarVersion++
                            DebugLog.i("原生 AR：已缓存当前绑定形象立绘 state=$state (${body.size / 1024}KB)")
                        }
                    }
                    "ar_reaction" -> {
                        val emo = head.optString("emotion").ifEmpty { "happy" }
                        val text = head.optString("text")
                        if (text.isNotEmpty()) {
                            arAvatarEmotion = emo
                            arAvatarReactionText = text
                            arAvatarReactionAt = head.optLong("at", System.currentTimeMillis())
                            arReactionVersion++
                            notifyUiDirty()
                        }
                    }
                    "talk_barge_result" -> talk?.bargeResult(head.optBoolean("ok"))
                    "ack" -> acks.offer(head)
                    "journal_ack" -> journalAcks.offer(head)
                    "note_ack" -> {
                        val id = head.optString("id")
                        if (id.isNotEmpty() && head.optBoolean("ok", false)) {
                            val localOnly = if (head.has("localOnly")) head.optBoolean("localOnly") else null
                            NoteStore.applyAck(this@PhoneService, id, head.optInt("rev", 1), head.optLong("updatedAt", System.currentTimeMillis()), localOnly)
                        }
                    }
                    "note_sync" -> {
                        NoteStore.applyRemoteSync(this@PhoneService, head.optJSONArray("notes"), head.optLong("serverNow", System.currentTimeMillis()))
                    }
                    "pc_state" -> {
                        val prevPc = pcOnline
                        cloudCore = head.optBoolean("cloudCore", true)
                        pcOnline = head.optBoolean("online", false)
                        cloudImage = head.optBoolean("cloudImage", false)
                        val nextState = if (cloudCore) (if (pcOnline) "已连云端 + 电脑" else "已连云端（电脑离线）") else status
                        if (nextState != status) DebugLog.i("节点状态：$nextState（cloudImage=$cloudImage）")
                        if (!pcOnline && liveOn) {
                            liveOn = false
                            liveNote = "电脑已离线，实时答题暂停"
                            main.post { liveNotify(liveNote) }
                        }
                        if (!pcOnline && companionOn) {
                            flushCompanionBurst()
                            companionGate.reset()
                            companionNote = "电脑已离线，实时陪伴待机（电脑上线自动恢复）"
                            companionVersion++
                        } else if (pcOnline && !prevPc && companionOn && !privacy) {
                            link?.send(JSONObject().put("type", "companion").put("on", true))
                            companionNote = "在听（静音 0 流量，戴耳机可耳语）"
                            companionVersion++
                        }
                        setStatus(nextState)
                        if (pcOnline != prevPc) TodayOverviewWidgetProvider.refreshAll(this@PhoneService)
                        if (pcOnline && !prevPc) {
                            synchronized(retryLock) { retryAfter.clear(); retryCount.clear() }
                            requestedStickers.clear()
                            usage?.resend(); bluetooth?.resend(); health?.kick()
                            flushNotes()
                            requestNoteSync()
                            if (zonePrivacy) sendZonePrivacyState(true, zonePlaceId, "enter", System.currentTimeMillis())
                            poke()
                        }
                    }
                    "privacy" -> {
                        val on = head.optBoolean("on")
                        manualPrivacy = on
                        applyPrivacyEffects(manualTurnedOn = on)
                        setStatus(status); poke()
                    }
                    "privacy_places" -> {
                        val list = AutoPrivacyStore.parseFromWire(head.optJSONArray("places"))
                        AutoPrivacyStore.save(this@PhoneService, list)
                        val tr = synchronized(autoPrivacyLock) {
                            autoPrivacyEngine.setPlaces(list, System.currentTimeMillis())
                        }
                        if (tr != null) onZoneTransition(tr, tellBrain = true)
                        if (list.any { it.enabled }) main.post { where?.start() }
                        val loc = where?.latestKnownForZone()
                        evaluateAutoPrivacy(loc?.latitude, loc?.longitude, loc?.accuracy)
                        DebugLog.i("自动隐私地点：已缓存 ${list.size} 处（启用 ${list.count { it.enabled }} 处）")
                    }
                    "zone_privacy_override" -> {
                        overrideZonePrivacyLocally(placeId = head.optString("placeId").ifBlank { null }, tellBrain = false)
                    }
                    "asks" -> onAsks(head)
                    "camera_request" -> {
                        if (privacy) return
                        val id = head.optString("id")
                        val goal = head.optString("goal").ifEmpty { "眼前画面" }
                        val prompt = head.optString("prompt")
                        val auto = head.optBoolean("auto", false)
                        if (id.isEmpty()) return
                        pendingCamId = id
                        pendingCamGoal = goal
                        pendingCamPrompt = prompt
                        pendingCamAuto = auto
                        camReqVersion++
                        DebugLog.i("镜头判断：大脑请求看一眼（auto=$auto, fg=$appForeground）")
                        if (!appForeground) {
                            main.post { showCameraRequestNotice(goal) }
                        }
                    }
                    "camera_ambient_pull" -> {
                        if (privacy) return
                        val id = head.optString("id")
                        if (id.isEmpty()) return
                        ambientPullId = id
                        ambientPullScene = head.optString("scene").ifEmpty { "auto" }
                        ambientPullCue = head.optString("cueText")
                        ambientPullTrigger = head.optString("trigger").ifEmpty { "speech_cue" }
                        ambientPullVersion++
                        DebugLog.i("眼镜预演：大脑旁听拉帧（scene=$ambientPullScene, trigger=$ambientPullTrigger）")
                    }
                    "camera_ambient_note" -> {
                        val title = head.optString("title").ifEmpty { "眼镜预演" }
                        val summary = head.optString("summary")
                        if (summary.isBlank()) return
                        val text = head.optString("text")
                        val at = head.optLong("at", System.currentTimeMillis())
                        val mandatory = head.optBoolean("mandatory", false)
                        ambientNoteTitle = title
                        ambientNoteSummary = summary
                        ambientNoteText = text
                        ambientNoteAt = at
                        ambientNoteMandatory = mandatory
                        ambientNoteHistory.add(0, AmbientNoteRecord(title, summary, text, at, mandatory))
                        while (ambientNoteHistory.size > 12) ambientNoteHistory.removeAt(ambientNoteHistory.size - 1)
                        ambientNoteVersion++
                        DebugLog.i("眼镜预演：收到静默卡片（mandatory=$mandatory）")
                        main.post { showAmbientNoteNotification(title, summary) }
                    }
                    "scene_state" -> {
                        brainScene = head.optString("scene")
                        brainPcSuppress = head.optString("pcSuppress")
                        brainSceneVersion++
                        DebugLog.i("场合同步：大脑当前场合=${brainScene.ifEmpty { "无" }}，电脑防误拍=${brainPcSuppress.ifEmpty { "无" }}")
                    }
                    "scan_mode_prompt" -> {
                        if (privacy) return
                        val active = head.optBoolean("active", false)
                        scanPromptActive = active
                        if (active) {
                            scanPromptBatchId = head.optString("batchId")
                            scanPromptQuestId = head.optString("questId")
                            scanPromptAskId = head.optInt("askId", 0)
                            scanPromptTitle = head.optString("title").ifEmpty { "线下多页材料" }
                            scanPromptSpec = head.optString("spec")
                            scanPromptWindowSec = head.optInt("windowSec", 90).coerceIn(30, 300)
                            scanDoneSummary = ""
                            main.post { showScanModePromptNotification(scanPromptTitle, scanPromptSpec) }
                        } else {
                            main.post { getSystemService(NotificationManager::class.java).cancel(SCAN_NOTE_ID) }
                        }
                        scanVersion++
                    }
                    "scan_page_result" -> {
                        val bId = head.optString("batchId")
                        val pIdx = head.optInt("pageIndex", 0)
                        if (bId.isNotEmpty() && pIdx > 0) {
                            scanFeedbacks["$bId:$pIdx"] = ScanPageFeedback(
                                batchId = bId,
                                pageIndex = pIdx,
                                ok = head.optBoolean("ok", true),
                                status = head.optString("status", "ok"),
                                issue = head.optString("issue", ""),
                                blurScore = head.optInt("blurScore", 0),
                                previewB64 = head.optString("previewB64", ""),
                                at = head.optLong("at", System.currentTimeMillis()),
                            )
                            scanVersion++
                        }
                    }
                    "scan_batch_done" -> {
                        scanPromptActive = false
                        val bid = head.optString("batchId")
                        val reviewPending = head.optBoolean("reviewPending", false)
                        scanDoneSummary = head.optString("summary", "多页材料已归档")
                        scanReviewBatchId = if (reviewPending) bid else ""
                        scanVersion++
                        main.post {
                            val nm = getSystemService(NotificationManager::class.java)
                            nm.cancel(SCAN_NOTE_ID)
                            if (reviewPending && bid.isNotBlank()) {
                                showScanReviewNotification(bid, scanDoneSummary)
                            } else {
                                nm.cancel(SCAN_REVIEW_NOTE_ID)
                            }
                            android.widget.Toast.makeText(this@PhoneService, scanDoneSummary, android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                    "calendar_query" -> replyCalendar(head.optString("id"))
                    "calendar_write" -> replyCalendarWrite(head)
                    "notice" -> {
                        val id = head.optString("id")
                        val title = head.optString("title")
                        val text = head.optString("text")
                        if (!shouldSuppressNotice(id, title, text)) {
                            main.post { showNotice(title, text, NOTICE_CHANNEL, id) }
                        } else {
                            DebugLog.i("提醒：跳过重复推送 ${id.ifBlank { title }}")
                        }
                        if (id.isNotEmpty()) {
                            outbox.addEvent(JSONObject().put("type", "notice_shown").put("id", id).put("at", System.currentTimeMillis()).put("seen", noticeVisibility(NOTICE_CHANNEL)))
                            poke()
                        }
                    }
                    "live_state" -> {
                        val on = head.optBoolean("on")
                        val hint = head.optString("hint")
                        DebugLog.i("实时答题：电脑说${if (on) "开" else "关"}${if (hint.isNotEmpty()) "（$hint）" else ""}")
                        if (on && !liveOn) answerHistory = emptyList()
                        liveOn = on
                        liveQ = ""
                        liveA = if (on) hint.ifEmpty { "开着，有人提问会在这里给答案" } else ""
                        liveNote = if (on && !(micOn && hub.running)) "要先开随身听，才听得到老师说话" else if (!on) hint else ""
                        main.post { liveNotify(if (on) "" else hint) }
                    }
                    "live_answer" -> {
                        if (!liveOn) return
                        liveQ = head.optString("q"); liveA = head.optString("a")
                        val entry = "问：$liveQ\n参考回答：$liveA"
                        if (entry != answerHistory.firstOrNull()) answerHistory = (listOf(entry) + answerHistory).take(20)
                        DebugLog.i("实时答题：答了一题")
                        main.post { liveNotify() }
                    }
                    "companion_state" -> {
                        val on = head.optBoolean("on")
                        val why = head.optString("why")
                        DebugLog.i("随身陪伴：电脑说${if (on) "开" else "关"}${if (why.isNotEmpty()) "（$why）" else ""}")
                        if (!on && companionOn) {
                            if (cloudCore && !pcOnline) {
                                companionNote = why.ifEmpty { "电脑离线，等待恢复" }
                            } else {
                                companionOn = false
                                setCompanionWanted(this@PhoneService, false)
                                companionGate.reset()
                                companionNote = why
                                main.post { updateHub() }
                            }
                        } else if (why.isNotEmpty()) {
                            companionNote = why
                        }
                        companionVersion++
                        main.post { setStatus(status) }
                    }
                    "companion_banter" -> {
                        if (privacy) return
                        val text = head.optString("text").trim()
                        if (text.isEmpty()) return
                        val channel = head.optString("channel").ifEmpty { "card" }
                        val angle = head.optString("angle")
                        val at = head.optLong("at", System.currentTimeMillis())
                        companionBanter = text
                        companionBanterAngle = angle
                        companionBanterAt = at
                        companionVersion++
                        DebugLog.i("随身吐槽：收到[$channel/$angle]（len=${text.length}）")
                        main.post {
                            val targetOut = if (channel == "whisper" && body.isNotEmpty() && !talkOn) findPrivateMediaOutput() else null
                            if (targetOut != null) {
                                playWhisperAudio(body, targetOut)
                                showCompanionBanterNotification(angle, text, whispered = true)
                            } else {
                                if (channel == "whisper" && body.isNotEmpty()) {
                                    DebugLog.i("随身吐槽：端侧复核未连私密媒体耳机或媒体已静音，强制降级为静默短卡防外放")
                                }
                                showCompanionBanterNotification(angle, text, whispered = false)
                            }
                        }
                    }
                    "my_profile_card_state" -> {
                        myProfileCardState = head
                        profileCardVersion++
                        onProfileCardChanged?.invoke()
                        notifyUiDirty()
                    }
                    "my_profile_card_published" -> {
                        myProfileCardPublished = head.optJSONObject("share") ?: head
                        profileCardVersion++
                        onProfileCardChanged?.invoke()
                        notifyUiDirty()
                    }
                    "profile_card_preview" -> {
                        profileCardPreview = head.optJSONObject("result") ?: head
                        profileCardImportResult = null
                        profileCardVersion++
                        onProfileCardChanged?.invoke()
                        notifyUiDirty()
                    }
                    "profile_card_import_result" -> {
                        profileCardImportResult = head.optJSONObject("result") ?: head
                        profileCardVersion++
                        onProfileCardChanged?.invoke()
                        notifyUiDirty()
                    }
                    "todos_sync" -> {
                        val arr = head.optJSONArray("items")
                        val list = ArrayList<PhoneTodoItem>()
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val o = arr.optJSONObject(i) ?: continue
                                list.add(
                                    PhoneTodoItem(
                                        id = o.optInt("id"),
                                        what = o.optString("what"),
                                        dueAt = o.optString("dueAt"),
                                        origin = o.optString("origin", "told"),
                                        watched = o.optBoolean("watched", false),
                                    ),
                                )
                            }
                        }
                        todos = list
                        todosVersion++
                        todosSyncSeq++
                        lastTodosSyncAt = System.currentTimeMillis()
                        TodayOverviewWidgetProvider.refreshAll(this@PhoneService)
                        notifyUiDirty()
                    }
                    "weather_sync" -> {
                        val t = head.optDouble("tempC", Double.NaN)
                        if (!t.isNaN()) {
                            weatherTempC = t
                            val lo = head.optDouble("lowC", Double.NaN)
                            val hi = head.optDouble("highC", Double.NaN)
                            weatherLowC = if (lo.isNaN()) null else lo
                            weatherHighC = if (hi.isNaN()) null else hi
                            weatherCode = head.optString("code", "cloudy")
                            weatherLabel = head.optString("label", "")
                            weatherUpdatedAt = head.optLong("updatedAt", System.currentTimeMillis())
                            weatherVersion++
                            TodayOverviewWidgetProvider.refreshAll(this@PhoneService)
                            notifyUiDirty()
                        }
                    }
                    "daily_report_sync" -> {
                        val periodKey = head.optString("periodKey").trim()
                        if (periodKey.isNotEmpty()) {
                            val hlArr = head.optJSONArray("highlights")
                            val hlList = ArrayList<String>()
                            if (hlArr != null) {
                                for (i in 0 until hlArr.length()) {
                                    val txt = hlArr.optString(i).trim()
                                    if (txt.isNotEmpty()) hlList.add(txt)
                                }
                            }
                            dailyReport = PhoneDailyReport(
                                periodKey = periodKey,
                                title = head.optString("title", periodKey),
                                moodLabel = head.optString("moodLabel", "平稳"),
                                moodScore = head.optDouble("moodScore", 0.0),
                                todosDone = head.optInt("todosDone", 0),
                                todosOverdue = head.optInt("todosOverdue", 0),
                                screenTotalMin = head.optInt("screenTotalMin", 0),
                                phoneScreenMin = if (head.has("phoneScreenMin") && !head.isNull("phoneScreenMin")) head.optInt("phoneScreenMin") else null,
                                sleepMin = if (head.has("sleepMin") && !head.isNull("sleepMin")) head.optInt("sleepMin") else null,
                                summaryText = head.optString("summaryText", ""),
                                personaNote = head.optString("personaNote", ""),
                                highlights = hlList,
                                isLivePreview = head.optBoolean("isLivePreview", false),
                                syncedAt = head.optLong("at", System.currentTimeMillis()),
                            )
                            dailyReportVersion++
                            notifyUiDirty()
                        }
                    }
                    "smart_watch_sync" -> {
                        val arr = head.optJSONArray("items")
                        val list = ArrayList<PhoneSmartWatchItem>()
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val o = arr.optJSONObject(i) ?: continue
                                val id = o.optString("id").trim()
                                val title = o.optString("title").trim()
                                if (id.isEmpty() || title.isEmpty()) continue
                                list.add(
                                    PhoneSmartWatchItem(
                                        id = id,
                                        kind = o.optString("kind", "stock"),
                                        title = title,
                                        state = o.optString("state", "active"),
                                        detail = o.optString("detail", ""),
                                        latestAlert = o.optString("latestAlert", ""),
                                        latestAlertAt = o.optLong("latestAlertAt", 0L),
                                    ),
                                )
                            }
                        }
                        smartWatches = list
                        smartWatchVersion++
                        notifyUiDirty()
                    }
                    "smarthome_sync" -> {
                        val arr = head.optJSONArray("devices")
                        val list = ArrayList<PhoneSmartDevice>()
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val o = arr.optJSONObject(i) ?: continue
                                val domArr = o.optJSONArray("domains")
                                val domains = ArrayList<String>()
                                if (domArr != null) {
                                    for (j in 0 until domArr.length()) domains.add(domArr.optString(j))
                                }
                                val portsArr = o.optJSONArray("ports")
                                val ports = ArrayList<PhoneSmartPort>()
                                if (portsArr != null) {
                                    for (j in 0 until portsArr.length()) {
                                        val po = portsArr.optJSONObject(j) ?: continue
                                        ports.add(
                                            PhoneSmartPort(
                                                label = po.optString("label"),
                                                powerW = po.optDouble("powerW", 0.0),
                                                protocol = po.optString("protocol"),
                                                active = po.optBoolean("active", false),
                                            ),
                                        )
                                    }
                                }
                                val metricsArr = o.optJSONArray("metrics")
                                val metrics = ArrayList<PhoneSmartMetric>()
                                if (metricsArr != null) {
                                    for (j in 0 until metricsArr.length()) {
                                        val mo = metricsArr.optJSONObject(j) ?: continue
                                        metrics.add(
                                            PhoneSmartMetric(
                                                label = mo.optString("label"),
                                                value = mo.optString("value"),
                                                sub = mo.optString("sub"),
                                                active = mo.optBoolean("active", false),
                                            ),
                                        )
                                    }
                                }
                                val qsObj = o.optJSONObject("quickSlider")
                                val quickSlider = if (qsObj != null) {
                                    PhoneQuickSlider(
                                        entityId = qsObj.optString("entityId"),
                                        domain = qsObj.optString("domain"),
                                        label = qsObj.optString("label"),
                                        value = qsObj.optInt("value"),
                                        min = qsObj.optInt("min"),
                                        max = qsObj.optInt("max"),
                                        unit = qsObj.optString("unit"),
                                    )
                                } else null
                                val qselObj = o.optJSONObject("quickSelect")
                                val quickSelect = if (qselObj != null) {
                                    val optsArr = qselObj.optJSONArray("options")
                                    val opts = ArrayList<String>()
                                    if (optsArr != null) {
                                        for (j in 0 until optsArr.length()) opts.add(optsArr.optString(j))
                                    }
                                    PhoneQuickSelect(
                                        entityId = qselObj.optString("entityId"),
                                        label = qselObj.optString("label"),
                                        current = qselObj.optString("current"),
                                        options = opts,
                                    )
                                } else null
                                list.add(
                                    PhoneSmartDevice(
                                        deviceKey = o.optString("deviceKey"),
                                        alias = o.optString("alias"),
                                        domains = domains,
                                        online = o.optBoolean("online", false),
                                        powerState = o.optString("powerState"),
                                        brightnessPct = if (o.has("brightnessPct")) o.optInt("brightnessPct") else null,
                                        totalPowerW = if (o.has("totalPowerW")) o.optDouble("totalPowerW") else null,
                                        summary = o.optString("summary"),
                                        metrics = metrics,
                                        quickSlider = quickSlider,
                                        quickSelect = quickSelect,
                                        ports = ports,
                                    ),
                                )
                            }
                        }
                        smartDevices = list
                        smartHomeVersion++
                        smartHomeSyncSeq++
                        TodayOverviewWidgetProvider.refreshAll(this@PhoneService)
                        notifyUiDirty()
                    }
                    "answer_result" -> {
                        answerNote = head.optString("text")
                        main.post { android.widget.Toast.makeText(this@PhoneService, answerNote, android.widget.Toast.LENGTH_SHORT).show() }
                    }
                }
            }
        }).also { it.start() }
        sender = Thread({ senderLoop() }, "sender").also { it.start() }
        shots?.start()
        callRecs?.start()
        where?.start()
        usage?.start()
        steps?.start()
        bluetooth?.start()
        health?.start()
        val cm = getSystemService(ConnectivityManager::class.java)
        val cb = object : ConnectivityManager.NetworkCallback() {
            private var last: Network? = null
            private var lastLanProbeNet: Network? = null
            private var lastLanProbeAt = 0L
            override fun onAvailable(network: Network) {
                if (network != last) { last = network; recheck(networkChanged = true) }
                main.postDelayed({ evaluateAutoPrivacy(null, null, null) }, 1200)
            }
            override fun onLost(network: Network) {
                recheck(networkChanged = false)
                main.postDelayed({
                    val loc = where?.latestKnownForZone()
                    evaluateAutoPrivacy(loc?.latitude, loc?.longitude, loc?.accuracy)
                }, 1200)
            }
            private fun recheck(networkChanged: Boolean) {
                main.removeCallbacksAndMessages("net")
                main.postAtTime({
                    val l = link ?: return@postAtTime
                    val wifi = l.onWifi()
                    val now = android.os.SystemClock.uptimeMillis()
                    val wantLanProbe = l.via == Link.Via.RELAY && wifi && (
                        (networkChanged && last != lastLanProbeNet) || now - lastLanProbeAt >= 5 * 60_000L
                    )
                    if (!l.online || wantLanProbe || (l.via == Link.Via.LAN && !wifi)) {
                        if (wantLanProbe) {
                            lastLanProbeNet = last
                            lastLanProbeAt = now
                        }
                        l.reconnect()
                    }
                }, "net", android.os.SystemClock.uptimeMillis() + 2000)
            }
        }
        try { cm.registerDefaultNetworkCallback(cb); netCb = cb } catch (e: Exception) { Log.w(TAG, "注册默认网络监听失败", e) }
        if (Build.VERSION.SDK_INT >= 31) {
            try {
                val wcb = object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
                    override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                        AutoPrivacyStore.updateWifiFromCapabilities(caps)
                        main.post { evaluateAutoPrivacy(null, null, null) }
                    }
                    override fun onLost(network: Network) {
                        AutoPrivacyStore.clearCachedWifi()
                        main.postDelayed({
                            val loc = where?.latestKnownForZone()
                            evaluateAutoPrivacy(loc?.latitude, loc?.longitude, loc?.accuracy)
                        }, 1200)
                    }
                }
                val req = NetworkRequest.Builder()
                    .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .build()
                cm.registerNetworkCallback(req, wcb)
                wifiCb = wcb
            } catch (e: Exception) {
                Log.w(TAG, "注册 Wi-Fi 围栏监听失败", e)
            }
        }
    }

    private fun replyCalendar(id: String) {
        if (!id.matches(Regex("[a-f0-9]{24}")) || privacy || !readingCalendar.compareAndSet(false, true)) return
        Thread({
            try {
                val result = PhoneCalendar.read(this, id)
                if (result.optString("status") == "ok" && !PhoneCalendar.enabled(this)) {
                    result.remove("items")
                    result.put("status", "off")
                }
                if (alive && !privacy) link?.send(result)
            } finally { readingCalendar.set(false) }
        }, "calendar-reader").start()
    }

    private fun replyCalendarWrite(req: JSONObject) {
        val id = req.optString("id")
        if (!id.matches(Regex("[a-f0-9]{24}")) || privacy || !writingCalendar.compareAndSet(false, true)) return
        Thread({
            try {
                val result = PhoneCalendar.write(this, req)
                if (alive && !privacy) {
                    link?.send(result)
                    if (result.optString("status") == "ok") {
                        link?.send(JSONObject().put("type", "calendar_changed"))
                    }
                }
            } finally { writingCalendar.set(false) }
        }, "calendar-writer").start()
    }

    private val heartbeat = object : Runnable {
        override fun run() {
            val l = link
            val bat = try { getSystemService(android.os.BatteryManager::class.java).getIntProperty(android.os.BatteryManager.BATTERY_PROPERTY_CAPACITY) } catch (e: Exception) { -1 }
            DebugLog.i("心跳：${if (l?.online == true) "连着·${if (l.via == Link.Via.LAN) "直连" else "中转"}" else "没连上"}｜没送的 ${outbox.count()} 件｜麦克风 ${if (hub.running) "开" else "关"}${if (hub.lastError.isNotEmpty()) "（${hub.lastError}）" else ""}｜随身听 ${if (micOn) "开" else "关"}｜陪伴 ${if (companionOn) "开" else "关"}｜唤醒词 ${if (wakeOn) "开" else "关"}｜隐私 ${if (privacy) "开" else "关"}｜电量 $bat%")
            main.postDelayed(this, 5 * 60_000)
        }
    }

    override fun onDestroy() {
        DebugLog.i("服务：被停了")
        main.removeCallbacksAndMessages(null)
        releaseToneGen()
        statusExec.shutdownNow()
        enroller = null
        scanFeedbacks.clear()
        manualPrivacy = false
        zonePrivacy = false
        zonePlaceId = ""
        zonePlaceName = ""
        zoneVersion++
        liveOn = false
        getSystemService(NotificationManager::class.java).cancel(LIVE_NOTE_ID)
        getSystemService(NotificationManager::class.java).cancel(COMPANION_NOTE_ID)
        stopWhisperPlayer()
        companionGate.reset()
        companionOn = false
        alive = false
        running = false
        poke()
        try { sender?.interrupt() } catch (_: Exception) { }
        sender = null
        link?.stop()
        link = null
        shots?.release()
        shots = null
        unregisterCallModeMonitor()
        callRecs?.release()
        callRecs = null
        where?.release()
        where = null
        usage?.release()
        steps?.release()
        steps = null
        usage = null
        bluetooth?.release()
        bluetooth = null
        health?.release()
        health = null
        mic?.release()
        mic = null
        talk?.stop()
        talk = null
        talkOn = false
        try { pcJournal.flushSteps() } catch (_: Exception) { }
        hub.release()
        OfflineSpeakerVerifier.closeSession()
        wakeDet = null
        wakeOn = false
        instance = null
        asks = null
        asksVersion++
        micOn = false
        cloudCore = false
        pcOnline = true
        cloudImage = false
        linkOnline = false
        val cm = getSystemService(ConnectivityManager::class.java)
        netCb?.let { try { cm.unregisterNetworkCallback(it) } catch (_: Exception) { } }
        netCb = null
        wifiCb?.let { try { cm.unregisterNetworkCallback(it) } catch (_: Exception) { } }
        wifiCb = null
        AutoPrivacyStore.clearCachedWifi()
        setStatus("停了")
        TodayOverviewWidgetProvider.refreshAll(this)
        super.onDestroy()
    }

    fun poke() = synchronized(wake) { wake.notifyAll() }
    private fun nap(ms: Long) = synchronized(wake) { wake.wait(ms) }

    private val retryLock = Any()
    private val retryAfter = HashMap<String, Long>()
    private val retryCount = HashMap<String, Int>()

    private fun senderLoop() {
        while (alive) {
            try {
                val l = link
                if (l == null || !l.online) { nap(5000); continue }
                if (privacy) { nap(30_000); continue }
                val ev = outbox.peekEvent()
                if (ev != null) {
                    if (l.send(JSONObject(ev.toString()))) outbox.popEvent(ev) else nap(2000)
                    continue
                }
                if (!cloudCore || pcOnline) {
                    val jb = pcJournal.peekBatch(50)
                    if (jb != null) {
                        sendJournalBatch(l, jb)
                        continue
                    }
                }
                val now = System.currentTimeMillis()
                val it = outbox.nextItem { item ->
                    if (!canUploadItem(item.kind)) return@nextItem false
                    val due = synchronized(retryLock) { retryAfter[item.id] ?: 0L }
                    now >= due
                }
                if (it == null) {
                    val nextDue = synchronized(retryLock) {
                        retryAfter.values.filter { it > now }.minOrNull()
                    }
                    val baseWait = if (cloudCore && !pcOnline) 15_000L else 60_000L
                    val waitMs = if (nextDue != null) minOf(baseWait, maxOf(2_000L, nextDue - now)) else baseWait
                    nap(waitMs)
                    continue
                }
                sendItem(l, it)
            } catch (e: InterruptedException) {
                return
            } catch (e: Exception) {
                Log.w(TAG, "送的时候出错", e)
                nap(5000)
            }
        }
    }

    private fun sendJournalBatch(l: Link, jb: PcJournal.Batch) {
        journalAcks.clear()
        val msg = JSONObject()
            .put("type", "journal_batch")
            .put("batchId", jb.batchId)
            .put("entries", jb.entries)
        if (!l.send(msg)) { nap(2000); return }
        val deadline = System.currentTimeMillis() + 25_000L
        while (alive && l.online) {
            val a = journalAcks.poll(1, TimeUnit.SECONDS) ?: if (System.currentTimeMillis() > deadline) break else continue
            if (a.optString("batchId") != jb.batchId) continue
            if (a.optBoolean("ok")) {
                pcJournal.ackBatch(jb.ids)
                DebugLog.i("离线变化日志：已补传 ${jb.ids.size} 条给电脑（剩余 ${pcJournal.count()} 条）")
            } else {
                nap(10_000)
            }
            return
        }
        nap(5000)
    }

    private fun canUploadItem(kind: String): Boolean {
        if (!cloudCore || pcOnline) return true
        return (kind == "shot" || kind == "photo") && cloudImage
    }

    private fun sendItem(l: Link, it: Outbox.Item) {
        acks.clear()
        val begin = JSONObject().put("type", "item_begin").put("itemId", it.id).put("kind", it.kind).put("name", it.name)
            .put("mime", it.mime).put("size", it.size).put("sha256", it.sha256).put("at", it.at)
        if (it.endAt != null) begin.put("endAt", it.endAt)
        if (!it.origin.isNullOrBlank()) begin.put("origin", it.origin)
        val capAt = it.capturedAt
        if (capAt != null && capAt > 0L) begin.put("capturedAt", capAt)
        if (!it.timeBasis.isNullOrBlank()) begin.put("timeBasis", it.timeBasis)
        if (!it.groupId.isNullOrBlank()) begin.put("groupId", it.groupId)
        if (!l.send(begin)) return
        it.file.inputStream().use { input ->
            val buf = ByteArray(512 * 1024)
            var off = 0L
            while (true) {
                val n = input.read(buf)
                if (n <= 0) break
                while (l.online && l.queued() > 2L * 1024 * 1024) Thread.sleep(50)
                if (!l.send(JSONObject().put("type", "item_chunk").put("itemId", it.id).put("offset", off), buf.copyOf(n))) return
                off += n
            }
        }
        if (!l.send(JSONObject().put("type", "item_end").put("itemId", it.id))) return
        val deadline = System.currentTimeMillis() + 120_000
        while (alive && l.online) {
            val a = acks.poll(1, TimeUnit.SECONDS) ?: if (System.currentTimeMillis() > deadline) break else continue
            if (a.optString("itemId") != it.id) continue
            if (a.optBoolean("ok") || !a.optBoolean("retry")) {
                outbox.remove(it.id)
                synchronized(retryLock) { retryAfter.remove(it.id); retryCount.remove(it.id) }
                lastSent = "${kindWord(it.kind)} ${if (a.optBoolean("ok")) "送到了" else "电脑不收：" + a.optString("why")}（${java.text.SimpleDateFormat("HH:mm").format(java.util.Date())}）"
                setStatus(status)
            } else {
                val waitMs = synchronized(retryLock) {
                    val attempts = (retryCount[it.id] ?: 0).coerceAtMost(5)
                    retryCount[it.id] = attempts + 1
                    val w = minOf(30_000L * (1L shl attempts), 15 * 60_000L)
                    retryAfter[it.id] = System.currentTimeMillis() + w
                    w
                }
                DebugLog.i("发件箱暂缓重传 ${it.kind}（${a.optString("why").ifEmpty { "稍后重试" }}，${waitMs / 1000}s 后再试）")
            }
            return
        }
        if (l.online) l.reconnect()
    }

    private val hub = MicHub(
        onFrame = { frame -> onFrame(frame) },
        onError = { err ->
            main.post {
                micNote = err
                setStatus(status)
            }
        },
    )
    private val companionGate = CompanionGate()
    private val whisperAudioAttrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private var whisperPlayer: MediaPlayer? = null
    private var whisperDeviceCb: AudioDeviceCallback? = null
    @Volatile private var whisperPlaying = false
    @Volatile private var wakeDet: Wake.Detector? = null
    @Volatile private var enroller: Wake.Enroller? = null
    private val enrollTakes = mutableListOf<ShortArray>()

    private fun hubWanted() = talkOn || enroller != null || (!privacy && !callPausingAmbientMic() && (micOn || companionOn || (wakeOn && wakeDet != null)))

    private fun callPausingAmbientMic(): Boolean = inCallMode && CallRecordWatcher.enabled(this)

    private fun handleAudioModeChanged(mode: Int) {
        val nowInCall = mode == AudioManager.MODE_IN_CALL || mode == AudioManager.MODE_IN_COMMUNICATION
        val prev = inCallMode
        if (nowInCall == prev) return
        inCallMode = nowInCall
        if (nowInCall) {
            if (CallRecordWatcher.enabled(this)) {
                DebugLog.i("通话中：暂停随身听/陪伴避免抢麦，挂断后由系统通话录音接棒")
                mic?.stop(sendQuietLast = false)
                companionGate.reset()
                stopWhisperPlayer()
                updateHub()
                setStatus(status)
            }
        } else {
            if (CallRecordWatcher.enabled(this)) {
                callRecs?.triggerSoon(4000L)
            }
            if (!privacy && !talkOn && (micOn || companionOn || wakeOn)) {
                if (micOn) mic?.start()
                val err = updateHub()
                if (err != null) micNote = err
                else if (micNote.isNotEmpty() && hub.running) micNote = ""
                setStatus(status)
            }
        }
    }

    private fun registerCallModeMonitor() {
        val am = getSystemService(AudioManager::class.java) ?: return
        inCallMode = am.mode == AudioManager.MODE_IN_CALL || am.mode == AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                val cb = AudioManager.OnModeChangedListener { mode ->
                    main.post { handleAudioModeChanged(mode) }
                }
                am.addOnModeChangedListener(mainExecutor, cb)
                audioModeCb = cb
            } catch (e: Exception) {
                Log.w(TAG, "注册通话状态监听失败", e)
            }
        }
    }

    private fun unregisterCallModeMonitor() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val cb = audioModeCb as? AudioManager.OnModeChangedListener
            if (cb != null) {
                try { getSystemService(AudioManager::class.java)?.removeOnModeChangedListener(cb) } catch (_: Exception) {}
            }
        }
        audioModeCb = null
        inCallMode = false
    }

    private fun syncOfflineSpeakerFromPc(manual: Boolean) {
        if (offlineSpeakerSyncing) return
        val pair = Pairing.load(this)
        val lanHosts = pair?.lan?.filter { it.isNotBlank() }.orEmpty()
        if (lanHosts.isEmpty()) {
            if (manual) {
                offlineSpeakerNote = "未找到电脑局域网地址，请在家里 Wi-Fi 下重新扫码配对"
                wakeVersion++
            }
            return
        }
        offlineSpeakerSyncing = true
        offlineSpeakerNote = "正在从家里电脑同步 27MB 离线声纹模型…"
        wakeVersion++
        Thread({
            var ok = false
            for (host in lanHosts) {
                val base = if (host.startsWith("http://") || host.startsWith("https://")) host else "http://$host"
                if (OfflineSpeakerVerifier.syncFromPc(this@PhoneService, base)) {
                    ok = true
                    break
                }
            }
            offlineSpeakerSyncing = false
            offlineSpeakerNote = if (ok) {
                "离线声纹已就绪（本地验证唤醒词）"
            } else if (manual) {
                "局域网同步未成功（请确认手机与电脑在同一 Wi-Fi 且电脑已运行 Partita）"
            } else {
                ""
            }
            wakeVersion++
            if (manual) {
                val msg = if (ok) "离线声纹同步完成" else "同步未成功，请确认在同一局域网"
                main.post { android.widget.Toast.makeText(this@PhoneService, msg, android.widget.Toast.LENGTH_SHORT).show() }
            }
        }, "offline-speaker-sync").start()
    }

    private fun updateHub(): String? {
        if (!hubWanted()) { hub.release(); try { goForeground(withMic = false) } catch (e: Exception) { }; return null }
        if (hub.running) return null
        try { goForeground(withMic = true) } catch (e: Exception) {
            Log.w(TAG, "麦克风：现在开不了", e); return "要打开桌宠 App 才能开麦克风"
        }
        return hub.ensure()
    }

    private fun onFrame(frame: ShortArray) {
        val t = talk
        if (talkOn && t != null) {
            t.onFrame(frame)
            if (talkUnconfirmed && micOn && !privacy) mic?.feed(frame)
            return
        }
        enroller?.let { it.feed(frame); micLevel = it.level.toInt(); micFloor = it.floor.toInt(); return }
        if (privacy) return
        if (micOn && !callPausingAmbientMic()) mic?.feed(frame)
        if (liveOn) link?.send(JSONObject().put("type", "live_audio"), pcmBytes(frame))
        if (companionOn && !whisperPlaying && (!cloudCore || pcOnline)) {
            val chunks = companionGate.onFrame(frame)
            if (chunks.isNotEmpty()) {
                val nowMs = System.currentTimeMillis()
                for (c in chunks) {
                    val head = JSONObject()
                        .put("type", "companion_audio")
                        .put("codec", "pcm16")
                        .put("eos", c.eos)
                        .put("at", nowMs)
                    val bytes = c.pcm?.let { pcmBytes(it) } ?: ByteArray(0)
                    link?.send(head, bytes)
                }
            }
        }
        if (wakeOn) wakeDet?.feed(frame)
    }

    private fun micOn() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            micNote = "没给麦克风权限"; return
        }
        setMicWanted(this, true)
        micOn = true
        if (mic == null) mic = MicRecorder(this, outbox, nightQuiet = { nightQuietNow() }) { poke(); setStatus(status) }
        if (!privacy && !talkOn && !callPausingAmbientMic()) mic?.start()
        micNote = updateHub() ?: ""
        if (micNote.isNotEmpty()) { micOn = false; mic?.stop() }
        if (liveOn && micOn && hub.running && liveNote.startsWith("要先开随身听")) { liveNote = ""; liveNotify() }
        setStatus(status)
    }

    private fun micOff() {
        setMicWanted(this, false)
        micOn = false
        mic?.stop()
        updateHub()
        setStatus(status)
    }

    private fun companionOn() {
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            companionNote = "没给麦克风权限"
            companionVersion++
            return
        }
        setCompanionWanted(this, true)
        companionOn = true
        companionGate.reset()
        val err = updateHub()
        if (err != null || !hub.running) {
            companionOn = false
            companionNote = err ?: hub.lastError
            companionVersion++
            setStatus(status)
            return
        }
        companionNote = when {
            privacy -> "隐私模式，先待机"
            cloudCore && !pcOnline -> "电脑离线，等待恢复"
            else -> {
                link?.send(JSONObject().put("type", "companion").put("on", true))
                "在听（静音 0 流量，戴耳机可耳语）"
            }
        }
        companionVersion++
        setStatus(status)
    }

    private fun companionOff() {
        setCompanionWanted(this, false)
        flushCompanionBurst()
        companionOn = false
        companionGate.reset()
        stopWhisperPlayer()
        link?.send(JSONObject().put("type", "companion").put("on", false))
        companionNote = ""
        companionVersion++
        updateHub()
        setStatus(status)
    }

    private fun flushCompanionBurst() {
        val tail = companionGate.flush() ?: return
        link?.send(
            JSONObject()
                .put("type", "companion_audio")
                .put("codec", "pcm16")
                .put("eos", tail.eos)
                .put("at", System.currentTimeMillis()),
            ByteArray(0),
        )
    }

    private fun findPrivateMediaOutput(): AudioDeviceInfo? {
        val am = getSystemService(AudioManager::class.java) ?: return null
        if (am.getStreamVolume(AudioManager.STREAM_MUSIC) <= 0) return null
        val phoneModel = Build.MODEL.orEmpty().trim()
        if (Build.VERSION.SDK_INT >= 33) {
            val routed = try {
                am.getAudioDevicesForAttributes(whisperAudioAttrs)
            } catch (_: Exception) {
                emptyList()
            }
            val infos = routed.map { PrivateAudioPolicy.OutputInfo(it.type, it.productName?.toString().orEmpty()) }
            return if (PrivateAudioPolicy.isRoutedExclusivelyToPrivateHeadset(infos, phoneModel)) routed.firstOrNull() else null
        }
        @Suppress("DEPRECATION")
        if (am.isSpeakerphoneOn || am.mode != AudioManager.MODE_NORMAL) return null
        val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        return outs.firstOrNull { d ->
            PrivateAudioPolicy.isPrivateMediaOutput(d.type, d.productName?.toString().orEmpty(), phoneModel)
        }
    }

    private fun playWhisperAudio(audio: ByteArray, initialTarget: AudioDeviceInfo) {
        stopWhisperPlayer()
        if (privacy || talkOn) return
        val targetOut = findPrivateMediaOutput() ?: return
        val am = getSystemService(AudioManager::class.java) ?: return
        whisperPlaying = true
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
                if (whisperPlaying && findPrivateMediaOutput() == null) {
                    DebugLog.i("随身吐槽：播放途中耳机断开，立即停播防切到外放")
                    stopWhisperPlayer()
                }
            }
        }
        whisperDeviceCb = cb
        try { am.registerAudioDeviceCallback(cb, main) } catch (_: Exception) { }

        val p = MediaPlayer()
        whisperPlayer = p
        try {
            p.setAudioAttributes(whisperAudioAttrs)
            p.setPreferredDevice(targetOut)
            p.setVolume(0.75f, 0.75f)
            p.setDataSource(object : MediaDataSource() {
                override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                    if (position >= audio.size) return -1
                    val n = minOf(size, (audio.size - position).toInt())
                    System.arraycopy(audio, position.toInt(), buffer, offset, n)
                    return n
                }
                override fun getSize(): Long = audio.size.toLong()
                override fun close() {}
            })
            p.setOnCompletionListener {
                if (whisperPlayer === it) stopWhisperPlayer() else try { it.release() } catch (_: Exception) { }
                companionGate.reset()
            }
            p.setOnErrorListener { mp, _, _ ->
                if (whisperPlayer === mp) stopWhisperPlayer() else try { mp.release() } catch (_: Exception) { }
                companionGate.reset()
                true
            }
            p.prepare()
            if (findPrivateMediaOutput() == null) {
                stopWhisperPlayer()
                return
            }
            p.start()
        } catch (e: Exception) {
            Log.w(TAG, "随身吐槽：耳语播不出来", e)
            stopWhisperPlayer()
        }
    }

    private fun stopWhisperPlayer() {
        val cb = whisperDeviceCb
        whisperDeviceCb = null
        if (cb != null) {
            try { getSystemService(AudioManager::class.java)?.unregisterAudioDeviceCallback(cb) } catch (_: Exception) { }
        }
        val p = whisperPlayer
        whisperPlayer = null
        whisperPlaying = false
        if (p != null) {
            try { p.stop() } catch (_: Exception) { }
            try { p.release() } catch (_: Exception) { }
        }
    }

    private fun showCompanionBanterNotification(angle: String, text: String, whispered: Boolean) {
        val open = PendingIntent.getActivity(
            this,
            9,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val tag = if (angle.isNotBlank()) " · $angle" else ""
        val title = if (whispered) "🎧 桌宠耳语$tag" else "💬 桌宠悄悄说$tag"
        val b = Notification.Builder(this, COMPANION_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setAutoCancel(true)
        getSystemService(NotificationManager::class.java).notify(COMPANION_NOTE_ID, b.build())
    }

    private fun wakeOn() {
        if (!Wake.ready(this)) { wakeNote = "先录名字"; wakeVersion++; return }
        Wake.setEnabled(this, true)
        wakeDet = Wake.Detector(this) { pre -> main.post { onWake(pre) } }
        wakeOn = true
        wakeNote = updateHub() ?: "在听名字"
        if (!hub.running) { wakeOn = false; wakeDet = null }
        wakeVersion++
        setStatus(status)
    }

    private fun wakeOff() {
        Wake.setEnabled(this, false)
        wakeOn = false
        wakeDet = null
        wakeNote = ""
        updateHub()
        wakeVersion++
        setStatus(status)
    }

    private fun onWake(pre: ShortArray) {
        if (talkOn || !wakeOn || privacy) return
        if (cloudCore && !pcOnline) {
            DebugLog.i("唤醒词：电脑离线无本机声纹核验，暂不响应唤醒词")
            return
        }
        DebugLog.i("唤醒词：像叫到了，交给电脑核是不是你")
        talkStart(pre)
    }

    private val toneLock = Any()
    private var activeToneGen: android.media.ToneGenerator? = null
    private val statusExec = java.util.concurrent.Executors.newSingleThreadExecutor { r ->
        Thread(r, "partita-status-note").apply { isDaemon = true }
    }
    private val statusPending = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun releaseToneGen() {
        synchronized(toneLock) {
            try { activeToneGen?.release() } catch (_: Exception) { }
            activeToneGen = null
        }
    }

    private fun ding() {
        try {
            releaseToneGen()
            val tg = android.media.ToneGenerator(android.media.AudioManager.STREAM_MUSIC, 70)
            synchronized(toneLock) { activeToneGen = tg }
            val started = tg.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 120)
            if (started) {
                main.postDelayed({
                    synchronized(toneLock) {
                        if (activeToneGen === tg) activeToneGen = null
                    }
                    try { tg.release() } catch (_: Exception) { }
                }, 400)
            } else {
                releaseToneGen()
            }
        } catch (_: Exception) {
            releaseToneGen()
        }
        try { getSystemService(android.os.Vibrator::class.java)?.vibrate(android.os.VibrationEffect.createOneShot(60, 120)) } catch (e: Exception) { }
    }

    private fun enrollStart() {
        if (talkOn) return
        enrollTakes.clear()
        enroller = Wake.Enroller { take -> main.post { onEnrollTake(take) } }
        val err = updateHub()
        if (err != null || !hub.running) { enroller = null; wakeNote = err ?: hub.lastError; wakeVersion++; return }
        mic?.stop()
        companionGate.reset()
        wakeNote = "请说名字（第 1 / ${Wake.TAKES} 遍）"
        wakeVersion++
        main.removeCallbacksAndMessages("enroll")
        main.postAtTime({ if (enroller != null) enrollEnd("太久没听到，先停了；再点一次重录") }, "enroll", android.os.SystemClock.uptimeMillis() + 40_000)
    }

    private fun onEnrollTake(take: ShortArray) {
        if (enroller == null) return
        enrollTakes.add(take)
        DebugLog.i("录名字：第 ${enrollTakes.size} 遍 ${take.size * 1000 / MicHub.RATE}ms")
        if (enrollTakes.size < Wake.TAKES) { wakeNote = "好，再说一遍（第 ${enrollTakes.size + 1} / ${Wake.TAKES} 遍）"; wakeVersion++; return }
        val lens = enrollTakes.map { it.size }
        if (lens.max() > lens.min() * 2) { enrollTakes.clear(); wakeNote = "几遍长短差太多，重来：请说名字（第 1 / ${Wake.TAKES} 遍）"; wakeVersion++; return }
        enrollTakes.forEachIndexed { i, pcm -> Wake.saveTake(this, i, pcm) }
        enrollEnd(null)
        wakeOn()
    }

    private fun enrollEnd(why: String?) {
        main.removeCallbacksAndMessages("enroll")
        enroller = null
        wakeNote = why ?: "录好了，在听名字"
        wakeVersion++
        if (micOn && !privacy && !talkOn) mic?.start()
        updateHub()
        setStatus(status)
    }

    @Volatile private var talk: Talk? = null
    private val chatLock: Any = chatItems
    private val replyBuf = StringBuilder()
    @Volatile private var talkUnconfirmed = false

    private fun addChatItem(item: PhoneChatItem) {
        synchronized(chatLock) {
            chatItems.add(item)
            while (chatItems.size > 30) chatItems.removeAt(0)
            val summary = if (item.text.isNotEmpty()) "${item.who}：${item.text}" else "${item.who}：[表情]"
            talkLines.add(summary)
            while (talkLines.size > 8) talkLines.removeAt(0)
        }
        talkVersion++
        setStatus(status)
    }

    private fun addTalkLine(s: String) {
        val isUser = s.startsWith("你：") || s.startsWith("我：")
        val who = if (s.startsWith("你：")) "你" else if (s.startsWith("我：")) "我" else "它"
        val body = s.replaceFirst(Regex("^(你|我|它)："), "").trim()
        addChatItem(PhoneChatItem(isUser = isUser, who = who, text = body.ifEmpty { s }))
    }

    private fun talkStart(pre: ShortArray? = null) {
        if (talkOn) return
        if (pre != null && cloudCore && !pcOnline) return
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED) { talkNote = "没给麦克风权限"; talkVersion++; return }
        val l = link
        if (l == null || !l.online) { talkNote = "还没连上"; talkVersion++; return }
        if (privacy) {
            talkNote = if (zonePrivacy && !manualPrivacy) "自动隐私地点内已暂停语音" else "电脑开着隐私模式"
            talkVersion++
            return
        }
        talkUnconfirmed = pre != null
        if (!talkUnconfirmed) mic?.stop()
        if (companionOn) flushCompanionBurst()
        stopWhisperPlayer()
        talkOn = true
        val err = updateHub()
        if (err != null || !hub.running) { talkOn = false; talkNote = err ?: hub.lastError; talkVersion++; if (micOn && !privacy) mic?.start(); return }
        val t = Talk({ head, body -> link?.send(head, body) ?: false }) { why -> talkStop(why, tellBrain = true) }
        talkNote = if (cloudCore && !pcOnline) "连云端说话…" else "连电脑…"
        synchronized(chatLock) { replyBuf.setLength(0) }
        talkVersion++
        l.send(JSONObject().put("type", "talk").put("on", true).put("wake", pre != null))
        t.start(pre)
        talk = t
        setStatus(status)
    }

    private fun talkStop(why: String, tellBrain: Boolean) {
        if (!talkOn) return
        talkOn = false
        talkUnconfirmed = false
        talk?.stop()
        talk = null
        wakeDet?.reset()
        if (tellBrain) link?.send(JSONObject().put("type", "talk").put("on", false))
        talkNote = why
        talkVersion++
        if (micOn && !privacy) mic?.start()
        updateHub()
        setStatus(status)
    }

    private fun liveAsk(on: Boolean) {
        val sent = link?.send(JSONObject().put("type", "live").put("on", on)) ?: false
        if (!sent) { liveNote = "没连上电脑，等连上再点"; main.post { android.widget.Toast.makeText(this, liveNote, android.widget.Toast.LENGTH_SHORT).show() } }
        else if (on && !(micOn && hub.running)) liveNote = "要先开随身听，才听得到老师说话"
    }

    private fun pcmBytes(pcm: ShortArray): ByteArray {
        val b = ByteArray(pcm.size * 2)
        for (i in pcm.indices) { val v = pcm[i].toInt(); b[i * 2] = (v and 0xff).toByte(); b[i * 2 + 1] = ((v shr 8) and 0xff).toByte() }
        return b
    }

    private fun normalizeNoticeText(s: String): String =
        s.trim()
            .replace(Regex("\\s+"), " ")
            .replace(Regex("[：:；;，,。.！!？?]"), "")
            .lowercase()
            .take(160)

    private fun shouldSuppressNotice(id: String, title: String, text: String): Boolean {
        val cleanText = text.trim()
        if (cleanText.isEmpty()) return true
        val now = System.currentTimeMillis()
        val cleanId = id.trim()
        val normTitle = normalizeNoticeText(title.ifBlank { "桌宠" })
        val normText = normalizeNoticeText(cleanText)
        val contentFp = "$normTitle|$normText"
        val bodyFp = if (normText.length >= 12) "body:$normText" else ""
        synchronized(noticeDedupLock) {
            val sp = getSharedPreferences("notice_dedup", MODE_PRIVATE)
            val seenIds = (sp.getString("seen_ids", "") ?: "").split('\n').filter { it.isNotEmpty() }.toMutableList()
            if (cleanId.isNotEmpty() && cleanId in seenIds) return true

            val recentEntries = LinkedHashMap<String, Long>()
            val rawRecent = sp.getString("recent_fp", "") ?: ""
            for (line in rawRecent.split('\n')) {
                val sep = line.lastIndexOf('\t')
                if (sep <= 0) continue
                val key = line.substring(0, sep)
                val ts = line.substring(sep + 1).toLongOrNull() ?: continue
                val maxAge = if (key.startsWith("body:")) 5 * 60_000L else 15 * 60_000L
                if (now - ts in 0 until maxAge) recentEntries[key] = ts
            }
            val checkContent = cleanId.isEmpty() || cleanId.startsWith("todo:") || cleanId.startsWith("ctodo:") || cleanId.matches(Regex("^\\d{13,}-\\d+$"))
            if (checkContent) {
                if (recentEntries.containsKey(contentFp)) return true
                if (bodyFp.isNotEmpty() && recentEntries.containsKey(bodyFp)) return true
            }

            if (cleanId.isNotEmpty()) seenIds.add(cleanId)
            recentEntries[contentFp] = now
            if (bodyFp.isNotEmpty()) recentEntries[bodyFp] = now
            val compactRecent = recentEntries.entries.toList().takeLast(80).joinToString("\n") { "${it.key}\t${it.value}" }
            sp.edit()
                .putString("seen_ids", seenIds.takeLast(300).joinToString("\n"))
                .putString("recent_fp", compactRecent)
                .apply()
            return false
        }
    }

    private fun timedNotice(head: JSONObject) {
        val id = head.optString("id")
        if (id.isEmpty()) return
        val title = head.optString("title")
        val text = head.optString("text")
        val sp = getSharedPreferences("timed", MODE_PRIVATE)
        val seen = (sp.getString("seen", "") ?: "").split('\n').filter { it.isNotEmpty() }
        if (id in seen || shouldSuppressNotice(id, title, text)) {
            DebugLog.i("定时提醒：$id 弹过了，不再弹")
            outbox.addEvent(JSONObject().put("type", "notice_shown").put("id", id).put("at", System.currentTimeMillis()).put("seen", noticeVisibility(TIMED_CHANNEL)))
            poke()
            return
        }
        sp.edit().putString("seen", (seen + id).takeLast(300).joinToString("\n")).apply()
        main.post { showNotice(title, text, TIMED_CHANNEL, id) }
        outbox.addEvent(JSONObject().put("type", "notice_shown").put("id", id).put("at", System.currentTimeMillis()).put("seen", noticeVisibility(TIMED_CHANNEL)))
        DebugLog.i("定时提醒：弹了 $id（${if (link?.online == true) "电脑连着" else "电脑没连着，回执先排着"}）")
        poke()
    }

    private fun showNotice(title: String, text: String, channel: String = NOTICE_CHANNEL, dedupKey: String = "") {
        if (text.isBlank()) return
        val open = PendingIntent.getActivity(this, 6, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val stableTag = dedupKey.trim().ifEmpty { "${normalizeNoticeText(title)}|${normalizeNoticeText(text)}" }.take(80)
        val b = Notification.Builder(this, channel)
            .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(title.ifBlank { "桌宠" }).setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true)
        if (channel == TIMED_CHANNEL) b.setCategory(Notification.CATEGORY_REMINDER)
        getSystemService(NotificationManager::class.java).notify(stableTag, NOTICE_NOTE_BASE, b.build())
        DebugLog.i("提醒：电脑推来一条（${noticeVisibility(channel)}）")
    }

    private fun showCameraRequestNotice(goal: String) {
        val open = PendingIntent.getActivity(
            this,
            7,
            Intent(this, MainActivity::class.java)
                .putExtra("camera_request", true)
                .putExtra(EXTRA_INTERNAL_NONCE, INTENT_NONCE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = Notification.Builder(this, TIMED_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("桌宠想看一眼")
            .setContentText("点击拍照：$goal")
            .setContentIntent(open)
            .setAutoCancel(true)
        getSystemService(NotificationManager::class.java).notify(99, b.build())
    }

    private fun showAmbientNoteNotification(title: String, summary: String) {
        val open = PendingIntent.getActivity(
            this,
            8,
            Intent(this, GlassesPreviewActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = Notification.Builder(this, AMBIENT_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("👓 $title")
            .setContentText(summary)
            .setStyle(Notification.BigTextStyle().bigText(summary))
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .setAutoCancel(true)
        getSystemService(NotificationManager::class.java).notify(AMBIENT_NOTE_ID, b.build())
    }

    private fun showScanModePromptNotification(title: String, spec: String) {
        val open = PendingIntent.getActivity(
            this,
            10,
            Intent(this, ScanMaterialActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val b = Notification.Builder(this, TIMED_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle("📄 多页连拍补料：$title")
            .setContentText(spec.ifBlank { "点开即可连续拍摄多页材料，大脑自动拉直去阴影并合并 PDF" })
            .setContentIntent(open)
            .setAutoCancel(true)
        getSystemService(NotificationManager::class.java).notify(SCAN_NOTE_ID, b.build())
    }

    private fun showScanReviewNotification(batchId: String, summary: String) {
        val confirmIntent = Intent(this, PhoneService::class.java).apply {
            action = ACTION_SCAN_CONFIRM
            putExtra("batchId", batchId)
        }
        val confirmPi = if (Build.VERSION.SDK_INT >= 26) {
            PendingIntent.getForegroundService(
                this,
                19,
                confirmIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        } else {
            PendingIntent.getService(
                this,
                19,
                confirmIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        }
        val b = Notification.Builder(this, TIMED_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_agenda)
            .setContentTitle("📄 材料整理核对卡（点确认立刻续跑）")
            .setContentText(summary)
            .setStyle(Notification.BigTextStyle().bigText(summary))
            .addAction(Notification.Action.Builder(null, "✓ 对，接着做", confirmPi).build())
            .setContentIntent(confirmPi)
            .setAutoCancel(true)
        getSystemService(NotificationManager::class.java).notify(SCAN_REVIEW_NOTE_ID, b.build())
    }

    private fun noticeVisibility(channel: String): String {
        val nm = getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) return "通知被关了"
        val imp = nm.getNotificationChannel(channel)?.importance ?: return "频道不在"
        return when {
            imp == NotificationManager.IMPORTANCE_NONE -> "这个频道被关了"
            imp >= NotificationManager.IMPORTANCE_HIGH -> "会弹横幅"
            imp >= NotificationManager.IMPORTANCE_DEFAULT -> "只进通知栏、有声音"
            else -> "只进通知栏、不响"
        }
    }

    private fun liveNotify(offHint: String = "") {
        val nm = getSystemService(NotificationManager::class.java)
        val open = PendingIntent.getActivity(this, 5, Intent(this, MainActivity::class.java)
            .putExtra("live_panel", true)
            .putExtra(EXTRA_INTERNAL_NONCE, INTENT_NONCE)
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        if (!liveOn) {
            if (offHint.isEmpty()) { nm.cancel(LIVE_NOTE_ID); return }
            nm.notify(LIVE_NOTE_ID, Notification.Builder(this, LIVE_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_menu_help).setContentTitle("实时答题关了").setContentText(offHint)
                .setStyle(Notification.BigTextStyle().bigText(offHint)).setContentIntent(open).setAutoCancel(true).build())
            return
        }
        val offIntent = Intent(this, PhoneService::class.java).setAction(ACTION_LIVE_OFF)
        val off = if (Build.VERSION.SDK_INT >= 26) {
            PendingIntent.getForegroundService(this, 4, offIntent, PendingIntent.FLAG_IMMUTABLE)
        } else {
            PendingIntent.getService(this, 4, offIntent, PendingIntent.FLAG_IMMUTABLE)
        }
        val title = if (liveQ.isEmpty()) "⚡ 实时答题开着" else "问：$liveQ"
        val text = listOf(liveNote, if (liveQ.isEmpty()) liveA else "$liveA（仅供参考）").filter { it.isNotEmpty() }.joinToString(" · ")
        nm.notify(LIVE_NOTE_ID, Notification.Builder(this, LIVE_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_help)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "关掉", off).build())
            .build())
    }

    private val seenAsksMap = LinkedHashMap<String, Long>()
    private var seenAsksLoaded = false
    private val seenAskTtlMs = 24 * 3600_000L

    private fun ensureSeenAsksLoaded(now: Long) {
        if (seenAsksLoaded) return
        seenAsksLoaded = true
        val raw = getSharedPreferences("asks_seen", MODE_PRIVATE).getString("keys_ts", "") ?: ""
        for (line in raw.split('\n')) {
            val sep = line.lastIndexOf('\t')
            if (sep <= 0) continue
            val k = line.substring(0, sep)
            val ts = line.substring(sep + 1).toLongOrNull() ?: continue
            if (now - ts in 0 until seenAskTtlMs) seenAsksMap[k] = ts
        }
    }

    private fun saveSeenAsks(now: Long) {
        val fresh = seenAsksMap.entries.filter { now - it.value in 0 until seenAskTtlMs }.takeLast(120)
        seenAsksMap.clear()
        for (e in fresh) seenAsksMap[e.key] = e.value
        getSharedPreferences("asks_seen", MODE_PRIVATE)
            .edit()
            .putString("keys_ts", fresh.joinToString("\n") { "${it.key}\t${it.value}" })
            .apply()
    }

    private fun onAsks(a: JSONObject) {
        val now = System.currentTimeMillis()
        ensureSeenAsksLoaded(now)
        asks = a
        asksVersion++
        val keys = mutableSetOf<String>()
        a.optJSONArray("execApprovals")?.let { for (i in 0 until it.length()) it.optJSONObject(i)?.let { o -> keys += "e:" + o.optString("id") } }
        a.optJSONObject("pending")?.let { keys += "p:" + it.optString("what") }
        a.optJSONArray("offers")?.let { for (i in 0 until it.length()) it.optJSONObject(i)?.let { o -> keys += "o:" + o.optString("id") } }
        a.optJSONArray("meetings")?.let { for (i in 0 until it.length()) it.optJSONObject(i)?.let { o -> keys += "m:" + o.optLong("id") } }
        a.optJSONArray("replies")?.let { for (i in 0 until it.length()) it.optJSONObject(i)?.let { o -> keys += "r:" + o.optString("id") } }
        val nm = getSystemService(NotificationManager::class.java)
        if (keys.isEmpty()) { nm.cancel(ASKS_NOTE_ID); return }
        val fresh = keys.filter { k ->
            val prev = seenAsksMap[k]
            prev == null || now - prev >= seenAskTtlMs
        }
        for (k in keys) seenAsksMap[k] = now
        saveSeenAsks(now)
        if (fresh.isEmpty()) return
        val first = a.optJSONArray("execApprovals")?.optJSONObject(0)?.let { "受控执行待批复：${it.optString("goal")}" }
            ?: a.optJSONObject("pending")?.optString("what")
            ?: a.optJSONArray("offers")?.optJSONObject(0)?.optString("ask")
            ?: a.optJSONArray("meetings")?.optJSONObject(0)?.let { "「${it.optString("source")}」里有要你做的事，要记进待办吗？" }
            ?: a.optJSONArray("replies")?.optJSONObject(0)?.let { "${it.optString("who")} 在等你回，拟了几种回法" }
            ?: ""
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        nm.notify(ASKS_NOTE_ID, Notification.Builder(this, ASKS_CHANNEL)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("桌宠有 ${AsksView.count(a)} 件事等你点头")
            .setContentText(first)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build())
    }

    private fun flushNotes() {
        val l = link ?: return
        if (!l.online) return
        val dirty = NoteStore.pendingDirty(this)
        for (n in dirty) {
            l.send(JSONObject().put("type", "note_upsert").put("note", n.toWireJson()))
        }
    }

    private fun requestNoteSync() {
        val l = link ?: return
        if (!l.online) return
        l.send(JSONObject().put("type", "note_sync_req").put("sinceMs", NoteStore.lastSyncMs(this)))
    }

    private fun kindWord(k: String) = when (k) { "shot" -> "截图"; "photo" -> "照片"; "audio" -> "录音"; else -> "文件" }

    private fun evaluateAutoPrivacy(lat: Double?, lon: Double?, accuracyM: Float?) {
        val wifiHash = AutoPrivacyStore.currentWifiHash(this)
        val now = System.currentTimeMillis()
        val cal = java.util.Calendar.getInstance()
        val rawDow = cal.get(java.util.Calendar.DAY_OF_WEEK)
        val dayOfWeekIso = if (rawDow == java.util.Calendar.SUNDAY) 7 else rawDow - 1
        val minuteOfDay = cal.get(java.util.Calendar.HOUR_OF_DAY) * 60 + cal.get(java.util.Calendar.MINUTE)
        val tr = synchronized(autoPrivacyLock) {
            autoPrivacyEngine.evaluate(lat, lon, accuracyM, wifiHash, now, dayOfWeekIso, minuteOfDay)
        }
        if (tr != null) onZoneTransition(tr, tellBrain = true)
    }

    private fun overrideZonePrivacyLocally(placeId: String?, tellBrain: Boolean) {
        val now = System.currentTimeMillis()
        val tr = synchronized(autoPrivacyLock) {
            autoPrivacyEngine.manualOverride(placeId, now)
        }
        if (tr != null) {
            onZoneTransition(tr, tellBrain = tellBrain)
        } else {
            zonePrivacy = false
            zonePlaceId = ""
            zonePlaceName = ""
            zoneVersion++
            applyPrivacyEffects(manualTurnedOn = false)
            if (tellBrain) sendZonePrivacyState(false, placeId ?: "", "temp_override", now)
            main.post { setStatus(status) }
            poke()
        }
    }

    private fun onZoneTransition(tr: ZoneTransition, tellBrain: Boolean) {
        zonePrivacy = tr.active
        zonePlaceId = if (tr.active) tr.placeId else ""
        zonePlaceName = if (tr.active) tr.placeName else ""
        zoneVersion++
        DebugLog.i("自动隐私地点：${if (tr.active) "进入隐私地点" else "解除/离开隐私地点"}（reason=${tr.reason}）")
        applyPrivacyEffects(manualTurnedOn = false)
        if (tellBrain) sendZonePrivacyState(tr.active, tr.placeId, tr.reason, tr.at)
        main.removeCallbacks(zoneRecheck)
        val needRecheck = synchronized(autoPrivacyLock) {
            autoPrivacyEngine.zoneActive || autoPrivacyEngine.suppressedPlaceId.isNotEmpty()
        }
        if (needRecheck && alive) main.postDelayed(zoneRecheck, 2 * 60_000L)
        main.post { setStatus(status) }
        poke()
    }

    private fun sendZonePrivacyState(active: Boolean, placeId: String, reason: String, at: Long) {
        val l = link ?: return
        if (!l.online) return
        val msg = JSONObject()
            .put("type", "zone_privacy_state")
            .put("active", active)
            .put("reason", reason)
            .put("at", at)
        if (placeId.isNotEmpty()) msg.put("placeId", placeId)
        l.send(msg)
    }

    private fun applyPrivacyEffects(manualTurnedOn: Boolean) {
        if (privacy) {
            mic?.discard()
            companionGate.reset()
            main.post { stopWhisperPlayer() }
            if (manualTurnedOn) main.post { talkStop("电脑开了隐私模式", tellBrain = false) }
        } else {
            if (micOn && !talkOn && !callPausingAmbientMic()) mic?.start()
            if (companionOn && !talkOn && (!cloudCore || pcOnline)) {
                link?.send(JSONObject().put("type", "companion").put("on", true))
            }
            usage?.resend()
        }
        main.post {
            val err = updateHub()
            if (err != null) {
                micNote = err
                setStatus(status)
            } else if (micNote.isNotEmpty() && hub.running) {
                micNote = ""
                setStatus(status)
            }
        }
    }

    private fun setStatus(text: String) {
        status = text
        if (!running) return
        if (!statusPending.compareAndSet(false, true)) return
        try {
            statusExec.execute {
                try {
                    Thread.sleep(150)
                } catch (_: InterruptedException) {
                    return@execute
                } finally {
                    statusPending.set(false)
                }
                if (!running) return@execute
                try {
                    getSystemService(NotificationManager::class.java).notify(NOTE_ID, note())
                } catch (_: Exception) { }
            }
        } catch (_: Exception) {
            statusPending.set(false)
        }
    }

    private fun note(): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val extra = buildString {
            if (talkOn) {
                val lastTalk = synchronized(chatLock) { talkLines.lastOrNull() }
                append("说话中 · ${lastTalk ?: talkNote} · ")
            }
            if (manualPrivacy) {
                append("隐私模式：先不送 · ")
            } else if (zonePrivacy) {
                append("🔒 自动隐私中（${zonePlaceName.ifEmpty { "隐私地点" }}）· 随身听已暂停 · ")
            }
            if (micOn && !privacy) {
                val errMsg = mic?.lastError?.ifEmpty { null } ?: hub.lastError.ifEmpty { null } ?: micNote.ifEmpty { null }
                val micStatus = when {
                    errMsg != null -> errMsg
                    !hub.running -> "已暂停（打开 App 恢复）"
                    else -> "在录"
                }
                append("随身听：$micStatus · ")
            }
            if (companionOn && !privacy) append(if (hub.running) "实时陪伴：在听 · " else "实时陪伴：已暂停 · ")
            if (wakeOn && !privacy && !talkOn) append("在听名字 · ")
            val n = outbox.count()
            if (n > 0) append("还有 $n 件没送 · ")
        }
        val talkIntent = PendingIntent.getActivity(
            this,
            3,
            Intent(this, MainActivity::class.java)
                .putExtra("talk", !talkOn)
                .putExtra(EXTRA_INTERNAL_NONCE, INTENT_NONCE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = Notification.Builder(this, CHANNEL)
            .addAction(Notification.Action.Builder(null, if (talkOn) "结束说话" else "说话", talkIntent).build())
            .setSmallIcon(android.R.drawable.stat_sys_upload_done)
            .setContentTitle(if (zonePrivacy && !manualPrivacy) "自动隐私中（${zonePlaceName.ifEmpty { "隐私地点" }}）" else "桌宠：$status")
            .setContentText(extra.ifEmpty { lastSent.ifEmpty { "后台运行中" } })
            .setContentIntent(open)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
        if (zonePrivacy && !manualPrivacy) {
            val overrideRaw = Intent(this, PhoneService::class.java).setAction(ACTION_ZONE_OVERRIDE)
            val overrideIntent = if (Build.VERSION.SDK_INT >= 26) {
                PendingIntent.getForegroundService(
                    this,
                    9,
                    overrideRaw,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            } else {
                PendingIntent.getService(
                    this,
                    9,
                    overrideRaw,
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            }
            builder.addAction(Notification.Action.Builder(null, "解除本次隐私", overrideIntent).build())
        }
        return builder.build()
    }

    private fun goForeground(withMic: Boolean = hubWanted()) {
        if (Build.VERSION.SDK_INT >= 34) {
            val type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE or (if (withMic) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
            startForeground(NOTE_ID, note(), type)
        } else startForeground(NOTE_ID, note())
    }
}
