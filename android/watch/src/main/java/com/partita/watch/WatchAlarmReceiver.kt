package com.partita.watch

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import com.partita.phone.DebugLog
import com.partita.phone.Pairing

class WatchAlarmReceiver : BroadcastReceiver() {
    companion object {
        private val lock = Any()
        private var handoffWakeLock: PowerManager.WakeLock? = null

        private fun acquireHandoffWakeLock(ctx: Context) {
            synchronized(lock) {
                try {
                    val pm = ctx.applicationContext.getSystemService(PowerManager::class.java) ?: return
                    val wl = handoffWakeLock ?: pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "partita:watch_alarm_handoff").apply {
                        setReferenceCounted(false)
                        handoffWakeLock = this
                    }
                    wl.acquire(25_000L)
                } catch (_: Exception) { }
            }
        }

        fun releaseHandoffWakeLock() {
            synchronized(lock) {
                try {
                    handoffWakeLock?.let { if (it.isHeld) it.release() }
                } catch (_: Exception) { }
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent?) {
        if (Pairing.load(context) == null) return
        val action = intent?.action ?: WatchService.ACTION_PERIODIC_TICK
        acquireHandoffWakeLock(context)
        try {
            DebugLog.init(context)
            DebugLog.i("⏰ 静态闹钟触发唤醒：action=$action serviceRunning=${WatchService.running}")
            WatchService.start(context, action)
        } catch (e: Exception) {
            releaseHandoffWakeLock()
            try { DebugLog.i("⏰ 静态闹钟拉起服务失败：${e.message}") } catch (_: Exception) { }
        }
    }
}
