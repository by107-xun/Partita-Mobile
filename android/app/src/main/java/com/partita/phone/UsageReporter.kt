package com.partita.phone

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import org.json.JSONObject

class UsageReporter(private val ctx: Context, private val send: (JSONObject) -> Boolean) {
    companion object {
        private const val PREFS = "usage"
        private const val POLL_MS = 60_000L
        private const val HEARTBEAT_MS = 5 * 60_000L
        private const val APP_TIME_MS = 15 * 60_000L

        fun enabled(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", true)
        fun setEnabled(ctx: Context, on: Boolean) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()

        fun hasUsageAccess(ctx: Context): Boolean {
            val ops = ctx.getSystemService(AppOpsManager::class.java)
            return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ctx.packageName) == AppOpsManager.MODE_ALLOWED
        }
    }

    private val thread = HandlerThread("usage").apply { start() }
    private val handler = Handler(thread.looper)
    private var screenOn = ctx.getSystemService(PowerManager::class.java).isInteractive
    private var lastApp = ""
    private var lastSentAt = 0L
    private var lastAppTimeElapsed = 0L
    private var loggedNoPerm = false
    private var registered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            handler.post {
                val act = i.action
                screenOn = act == Intent.ACTION_SCREEN_ON || act == Intent.ACTION_USER_PRESENT
                if (!screenOn) lastApp = ""
                report(force = true)
                if (act == Intent.ACTION_SCREEN_OFF || act == Intent.ACTION_USER_PRESENT) {
                    val elapsed = SystemClock.elapsedRealtime()
                    if (lastAppTimeElapsed == 0L || elapsed - lastAppTimeElapsed >= APP_TIME_MS) {
                        sendAppTime(2)
                    }
                }
            }
        }
    }

    private val poll = object : Runnable {
        override fun run() {
            if (screenOn) report(force = false)
            handler.postDelayed(this, POLL_MS)
        }
    }

    private val appTimeTick = object : Runnable {
        override fun run() {
            sendAppTime(2)
            handler.postDelayed(this, APP_TIME_MS)
        }
    }

    fun start() {
        if (!enabled(ctx)) { stop(); return }
        if (registered) return
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= 33) {
            ctx.registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            ctx.registerReceiver(receiver, filter)
        }
        registered = true
        handler.post { report(force = true) }
        handler.postDelayed(poll, POLL_MS)
        handler.postDelayed(appTimeTick, APP_TIME_MS)
    }

    fun stop() {
        if (registered) { try { ctx.unregisterReceiver(receiver) } catch (e: Exception) { } }
        registered = false
        handler.removeCallbacks(poll)
        handler.removeCallbacks(appTimeTick)
    }

    fun release() { stop(); thread.quitSafely() }

    fun resend() = handler.post { report(force = true); sendAppTime(7) }

    private fun sendAppTime(days: Int) {
        if (!enabled(ctx) || PhoneService.privacy) return
        if (!hasUsageAccess(ctx)) {
            if (!loggedNoPerm) {
                loggedNoPerm = true
                DebugLog.i("用时：尚未授予「使用情况访问权限」，跳过各 App 时长统计")
            }
            return
        }
        loggedNoPerm = false
        try {
            val msg = AppTime.message(ctx, days) ?: return
            if (send(msg)) {
                lastAppTimeElapsed = SystemClock.elapsedRealtime()
            } else {
                DebugLog.i("用时：app_time 暂未发出（链路未就绪）")
            }
        } catch (e: Exception) { DebugLog.i("用时：没算出来（${e.message}）") }
    }

    private fun report(force: Boolean) {
        if (!enabled(ctx) || PhoneService.privacy) return
        val app = if (screenOn) foregroundApp() ?: lastApp else ""
        val now = System.currentTimeMillis()
        if (!force && app == lastApp && now - lastSentAt < HEARTBEAT_MS) return
        val msg = JSONObject().put("type", "usage").put("screenOn", screenOn).put("at", now)
        if (app.isNotEmpty()) msg.put("app", app)
        if (send(msg)) { lastApp = app; lastSentAt = now }
    }

    private fun foregroundApp(): String? {
        if (!hasUsageAccess(ctx)) return null
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return null
        val now = System.currentTimeMillis()
        val ev = usm.queryEvents(now - 2 * 60_000, now) ?: return null
        val e = UsageEvents.Event()
        var pkg: String? = null
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) pkg = e.packageName
        }
        if (pkg == null) return null
        return try {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        } catch (e: Exception) { pkg }
    }
}
