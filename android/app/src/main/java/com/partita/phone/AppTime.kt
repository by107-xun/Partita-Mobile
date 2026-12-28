package com.partita.phone

import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

object AppTime {
    private fun formatDay(ms: Long): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(ms)

    private fun dayRange(back: Int): Pair<Long, Long> {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
        c.add(Calendar.DAY_OF_YEAR, -back)
        val start = c.timeInMillis
        c.add(Calendar.DAY_OF_YEAR, 1)
        return start to c.timeInMillis
    }

    private fun skipped(ctx: Context): Set<String> {
        val out = mutableSetOf("com.android.systemui")
        try {
            val home = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
            for (r in ctx.packageManager.queryIntentActivities(home, 0)) out += r.activityInfo.packageName
        } catch (e: Exception) { }
        return out
    }

    fun day(ctx: Context, back: Int): Map<String, Long>? {
        if (!UsageReporter.hasUsageAccess(ctx)) return null
        val usm = ctx.getSystemService(UsageStatsManager::class.java) ?: return null
        val (start, end) = dayRange(back)
        val stop = minOf(end, System.currentTimeMillis())
        if (stop <= start) return emptyMap()
        val ev = usm.queryEvents(start - 2 * 3600_000L, stop)
        val total = mutableMapOf<String, Long>()
        if (ev != null) {
            val e = UsageEvents.Event()
            var cur: String? = null
            val activeClasses = mutableSetOf<String>()
            var since = 0L
            fun close(at: Long) {
                val c = cur ?: return
                val a = maxOf(since, start); val b = minOf(at, stop)
                if (b > a) total[c] = (total[c] ?: 0L) + (b - a)
                cur = null
                activeClasses.clear()
            }
            while (ev.hasNextEvent()) {
                ev.getNextEvent(e)
                val pkg = e.packageName ?: continue
                val cls = e.className ?: ""
                when (e.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> {
                        if (cur != pkg) {
                            close(e.timeStamp)
                            cur = pkg
                            since = e.timeStamp
                        }
                        activeClasses.add(cls)
                    }
                    UsageEvents.Event.ACTIVITY_PAUSED -> {
                        if (cur == pkg) {
                            activeClasses.remove(cls)
                            if (activeClasses.isEmpty()) close(e.timeStamp)
                        }
                    }
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE, UsageEvents.Event.KEYGUARD_SHOWN, UsageEvents.Event.DEVICE_SHUTDOWN -> close(e.timeStamp)
                }
            }
            close(stop)
        }
        if (total.isEmpty() && back >= 1) {
            try {
                val stats = usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, start, stop)
                if (stats != null) {
                    for (st in stats) {
                        val ms = st.totalTimeInForeground
                        if (ms <= 0L) continue
                        val pkg = st.packageName ?: continue
                        if (st.lastTimeStamp > start && st.firstTimeStamp < stop) {
                            total[pkg] = (total[pkg] ?: 0L) + ms
                        }
                    }
                }
            } catch (_: Exception) { }
        }
        val skip = skipped(ctx)
        return total.filterKeys { it !in skip }.mapValues { it.value / 1000 }.filterValues { it > 0 }
    }

    private fun label(ctx: Context, pkg: String): String = try {
        val pm = ctx.packageManager
        pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
    } catch (e: Exception) { pkg }

    fun message(ctx: Context, days: Int): JSONObject? {
        val arr = JSONArray()
        for (back in 0 until days) {
            val m = day(ctx, back) ?: return null
            val apps = JSONArray()
            for ((pkg, sec) in m.entries.sortedByDescending { it.value }) {
                apps.put(JSONObject().put("pkg", pkg).put("name", label(ctx, pkg)).put("sec", sec))
            }
            arr.put(JSONObject().put("day", formatDay(dayRange(back).first)).put("apps", apps))
        }
        return JSONObject().put("type", "app_time").put("days", arr)
    }
}
