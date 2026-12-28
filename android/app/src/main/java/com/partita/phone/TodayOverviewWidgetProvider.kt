package com.partita.phone

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import kotlin.math.roundToInt

class TodayOverviewWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            updateOne(context, appWidgetManager, id)
        }
    }

    companion object {
        fun refreshAll(context: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(context)
                val ids = mgr.getAppWidgetIds(ComponentName(context, TodayOverviewWidgetProvider::class.java))
                for (id in ids) updateOne(context, mgr, id)
            } catch (_: Throwable) { }
        }

        private fun updateOne(context: Context, mgr: AppWidgetManager, appWidgetId: Int) {
            val rv = RemoteViews(context.packageName, R.layout.today_overview_widget)

            val statusText = when {
                !PhoneService.linkOnline -> PhoneService.status.ifBlank { "待重连" }
                PhoneService.cloudCore && !PhoneService.pcOnline -> "云端在线"
                PhoneService.cloudCore && PhoneService.pcOnline -> "云端+电脑"
                else -> "已连电脑"
            }
            rv.setTextViewText(R.id.tw_status, statusText)

            val open = PhoneService.todos
            val nextTimed = open.filter { it.dueAt.isNotBlank() }.minByOrNull { it.dueAt } ?: open.firstOrNull()
            val todoLine = if (nextTimed != null) {
                val due = nextTimed.dueAt.takeIf { it.length >= 16 }?.substring(5, 16)?.replace("T", " ") ?: ""
                if (due.isNotEmpty()) "${nextTimed.what}（$due）" else nextTimed.what
            } else if (PhoneService.lastTodosSyncAt == 0L) {
                "等待同步今日待办…"
            } else {
                "今日待办已全部清零"
            }
            rv.setTextViewText(R.id.tw_next_todo, todoLine)

            val metaParts = ArrayList<String>()
            val temp = PhoneService.weatherTempC
            if (temp != null) {
                val label = PhoneService.weatherLabel.ifBlank { "天气" }
                val rainTip = if (PhoneService.weatherCode.contains("rain", true) || label.contains("雨")) " · 记得带伞" else ""
                metaParts.add("${temp.roundToInt()}° $label$rainTip")
            }
            metaParts.add("待办 ${open.size} 条")
            val onlineDevs = PhoneService.smartDevices.count { it.online }
            if (onlineDevs > 0) metaParts.add("家居 $onlineDevs 台在线")
            rv.setTextViewText(R.id.tw_meta, metaParts.joinToString("  ·  "))

            val openIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
            val pi = PendingIntent.getActivity(
                context,
                401,
                openIntent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            rv.setOnClickPendingIntent(R.id.today_widget_root, pi)
            mgr.updateAppWidget(appWidgetId, rv)
        }
    }
}
