package com.partita.phone

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews

class QuickNoteWidgetProvider : AppWidgetProvider() {
    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        for (id in appWidgetIds) {
            appWidgetManager.updateAppWidget(id, buildViews(context))
        }
    }

    companion object {
        private val ROW_IDS = intArrayOf(
            R.id.widget_row_0,
            R.id.widget_row_1,
            R.id.widget_row_2,
            R.id.widget_row_3,
            R.id.widget_row_4,
        )

        fun refreshAll(context: Context) {
            try {
                val ctx = context.applicationContext
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, QuickNoteWidgetProvider::class.java))
                if (ids.isEmpty()) return
                val views = buildViews(ctx)
                for (id in ids) mgr.updateAppWidget(id, views)
            } catch (_: Throwable) { }
        }

        private fun buildViews(ctx: Context): RemoteViews {
            val views = RemoteViews(ctx.packageName, R.layout.widget_quick_note)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE

            val openListIntent = Intent(ctx, NotesActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            views.setOnClickPendingIntent(
                R.id.widget_header,
                PendingIntent.getActivity(ctx, 4100, openListIntent, flags),
            )

            val addIntent = Intent(ctx, QuickNoteSheetActivity::class.java).apply {
                putExtra(QuickNoteSheetActivity.EXTRA_SOURCE, "widget")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            views.setOnClickPendingIntent(
                R.id.widget_add_btn,
                PendingIntent.getActivity(ctx, 4101, addIntent, flags),
            )

            val active = NoteSyncModel.sortActiveForWidget(NoteStore.listAll(ctx), ROW_IDS.size)
            views.setViewVisibility(R.id.widget_empty, if (active.isEmpty()) View.VISIBLE else View.GONE)

            for (i in ROW_IDS.indices) {
                val viewId = ROW_IDS[i]
                val note = active.getOrNull(i)
                if (note == null) {
                    views.setViewVisibility(viewId, View.GONE)
                    continue
                }
                val prefix = buildString {
                    if (note.pinned) append("📌 ")
                    if (note.localOnly) append("🔒 ")
                    val badge = NoteSyncModel.checklistBadge(note.body)
                    if (badge.isNotEmpty()) append("$badge ")
                }
                val title = NoteSyncModel.displayTitle(note)
                val suffix = if (note.dirty) " ·" else ""
                views.setTextViewText(viewId, "$prefix$title$suffix")
                views.setViewVisibility(viewId, View.VISIBLE)

                val editIntent = Intent(ctx, QuickNoteSheetActivity::class.java).apply {
                    putExtra(QuickNoteSheetActivity.EXTRA_NOTE_ID, note.id)
                    putExtra(QuickNoteSheetActivity.EXTRA_SOURCE, "widget")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                }
                views.setOnClickPendingIntent(
                    viewId,
                    PendingIntent.getActivity(ctx, 4110 + i, editIntent, flags),
                )
            }
            return views
        }
    }
}
