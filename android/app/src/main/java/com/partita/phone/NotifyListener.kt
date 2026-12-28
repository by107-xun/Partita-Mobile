package com.partita.phone

import android.app.Notification
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import org.json.JSONObject

class NotifyListener : NotificationListenerService() {
    companion object {
        private const val PREFS = "notify"
        private const val REPEAT_MS = 10 * 60_000L
        fun enabled(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", true)
        fun setEnabled(ctx: Context, on: Boolean) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
        fun allowed(ctx: Context): Boolean {
            val list = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
            return list.contains(ctx.packageName)
        }
    }

    private val recent = HashMap<String, Long>()
    private lateinit var outbox: Outbox

    override fun onCreate() {
        super.onCreate()
        outbox = Outbox(this)
        DebugLog.init(this)
    }

    override fun onListenerConnected() { DebugLog.i("通知：连上了系统的通知使用权") }

    override fun onNotificationPosted(sbn: StatusBarNotification) {
        if (!enabled(this) || PhoneService.privacy || sbn.packageName == packageName) return
        val n = sbn.notification ?: return
        val x = n.extras ?: return
        val title = x.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim().orEmpty()
        val lines = x.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.joinToString(" ") { it.toString() }
        val text = (x.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString() ?: lines ?: x.getCharSequence(Notification.EXTRA_TEXT)?.toString()).orEmpty().trim()
        if (title.isNotEmpty() || text.isNotEmpty()) {
            CallRecordWatcher.noteCallHintFromNotification(sbn.packageName, title, text, sbn.postTime)
        }
        if (sbn.isOngoing || n.flags and (Notification.FLAG_GROUP_SUMMARY or Notification.FLAG_FOREGROUND_SERVICE) != 0) return
        if (n.category in setOf(Notification.CATEGORY_TRANSPORT, Notification.CATEGORY_SERVICE, Notification.CATEGORY_PROGRESS, Notification.CATEGORY_SYSTEM)) return
        if (title.isEmpty() && text.isEmpty()) return
        val now = System.currentTimeMillis()
        val key = "${sbn.packageName}|$title|$text"
        recent.entries.removeAll { now - it.value > REPEAT_MS }
        if (recent.put(key, now) != null) return
        val app = try { packageManager.getApplicationLabel(packageManager.getApplicationInfo(sbn.packageName, 0)).toString() } catch (e: Exception) { sbn.packageName }
        outbox.addEvent(JSONObject().put("type", "notification").put("pkg", sbn.packageName).put("app", app)
            .put("title", title.take(80)).put("text", text.take(500)).put("at", sbn.postTime))
        DebugLog.i("通知：递了一条（$app）")
        PhoneService.pokeSender(this)
    }
}
