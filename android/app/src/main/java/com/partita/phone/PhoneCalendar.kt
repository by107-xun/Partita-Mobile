package com.partita.phone

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import android.provider.CalendarContract.Instances
import org.json.JSONArray
import org.json.JSONObject
import java.util.TimeZone

object PhoneCalendar {
    private const val DAYS = 7 * 24 * 60 * 60 * 1000L
    private const val LIMIT = 50

    fun enabled(ctx: Context): Boolean = ctx.getSharedPreferences("phone_calendar", Context.MODE_PRIVATE).getBoolean("enabled", false)

    fun setEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences("phone_calendar", Context.MODE_PRIVATE).edit().putBoolean("enabled", enabled).apply()
    }

    fun writeEnabled(ctx: Context): Boolean = ctx.getSharedPreferences("phone_calendar", Context.MODE_PRIVATE).getBoolean("write_enabled", false)

    fun setWriteEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences("phone_calendar", Context.MODE_PRIVATE).edit().putBoolean("write_enabled", enabled).apply()
    }

    fun hasPermission(ctx: Context): Boolean = ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun hasWritePermission(ctx: Context): Boolean =
        hasPermission(ctx) && ctx.checkSelfPermission(Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun read(ctx: Context, id: String): JSONObject {
        val result = JSONObject().put("type", "calendar_result").put("id", id)
        if (!enabled(ctx)) return result.put("status", "off")
        if (!hasPermission(ctx)) return result.put("status", "permission")
        val now = System.currentTimeMillis()
        val projection = arrayOf(Instances.EVENT_ID, Instances.BEGIN, Instances.END, Events.TITLE, Events.ALL_DAY, Events.STATUS, Events.SELF_ATTENDEE_STATUS)
        val items = JSONArray()
        try {
            val cursor = Instances.query(ctx.contentResolver, projection, now, now + DAYS)
                ?: return result.put("status", "error")
            cursor.use {
                while (items.length() < LIMIT && it.moveToNext()) {
                    if (it.getInt(5) == Events.STATUS_CANCELED || it.getInt(6) == android.provider.CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                    val start = it.getLong(1)
                    val end = it.getLong(2)
                    if (end < start || end < now || start > now + DAYS) continue
                    items.put(JSONObject()
                        .put("id", "${it.getLong(0)}:$start")
                        .put("title", it.getString(3).orEmpty().take(160))
                        .put("start", start)
                        .put("end", end)
                        .put("allDay", it.getInt(4) != 0))
                }
            }
        } catch (_: SecurityException) {
            return result.put("status", "permission")
        } catch (_: RuntimeException) {
            return result.put("status", "error")
        }
        return result.put("status", "ok").put("items", items)
    }

    private fun findPrimaryWritableCalendarId(ctx: Context): Long? {
        val proj = arrayOf(Calendars._ID, Calendars.IS_PRIMARY, Calendars.VISIBLE, Calendars.CALENDAR_ACCESS_LEVEL)
        var visibleFallback: Long? = null
        var anyFallback: Long? = null
        ctx.contentResolver.query(Calendars.CONTENT_URI, proj, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val calId = c.getLong(0)
                val primary = c.getInt(1) == 1
                val visible = c.getInt(2) != 0
                val access = c.getInt(3)
                if (access < Calendars.CAL_ACCESS_CONTRIBUTOR) continue
                if (primary && visible) return calId
                if (visible && visibleFallback == null) visibleFallback = calId
                if (anyFallback == null) anyFallback = calId
            }
        }
        return visibleFallback ?: anyFallback
    }

    private fun parseBaseEventId(raw: String): Long? {
        val clean = raw.trim().substringBefore(":")
        return clean.toLongOrNull()?.takeIf { it > 0 }
    }

    fun write(ctx: Context, req: JSONObject): JSONObject {
        val id = req.optString("id")
        val op = req.optString("op")
        val result = JSONObject().put("type", "calendar_write_result").put("id", id).put("op", op)
        if (!writeEnabled(ctx)) return result.put("status", "off")
        if (!hasWritePermission(ctx)) return result.put("status", "permission")

        return try {
            when (op) {
                "create" -> {
                    val title = req.optString("title").trim().take(160)
                    val start = req.optLong("start", -1L)
                    val end = req.optLong("end", -1L)
                    if (title.isEmpty() || start <= 0L || end < start) {
                        return result.put("status", "error").put("detail", "新建日程参数无效")
                    }
                    val calId = findPrimaryWritableCalendarId(ctx)
                        ?: return result.put("status", "error").put("detail", "未找到可写入的手机日历账户")
                    val allDay = req.optBoolean("allDay", false)
                    val values = ContentValues().apply {
                        put(Events.CALENDAR_ID, calId)
                        put(Events.TITLE, title)
                        put(Events.DTSTART, start)
                        put(Events.DTEND, end)
                        put(Events.ALL_DAY, if (allDay) 1 else 0)
                        put(Events.EVENT_TIMEZONE, if (allDay) "UTC" else TimeZone.getDefault().id)
                        val desc = req.optString("description").trim().take(500)
                        if (desc.isNotEmpty()) put(Events.DESCRIPTION, desc)
                        val loc = req.optString("location").trim().take(160)
                        if (loc.isNotEmpty()) put(Events.EVENT_LOCATION, loc)
                    }
                    val uri = ctx.contentResolver.insert(Events.CONTENT_URI, values)
                        ?: return result.put("status", "error").put("detail", "系统日历插入失败")
                    val newId = ContentUris.parseId(uri)
                    result.put("status", "ok").put("eventId", "$newId:$start")
                }

                "update" -> {
                    val eventId = parseBaseEventId(req.optString("eventId"))
                        ?: return result.put("status", "error").put("detail", "事件 ID 无效")
                    val values = ContentValues()
                    val title = req.optString("title").trim().take(160)
                    if (title.isNotEmpty()) values.put(Events.TITLE, title)
                    val start = if (req.has("start")) req.optLong("start", -1L) else -1L
                    val end = if (req.has("end")) req.optLong("end", -1L) else -1L
                    val hasAllDay = req.has("allDay")
                    val allDayVal = req.optBoolean("allDay", false)
                    if (start > 0L && end >= start) {
                        values.put(Events.DTSTART, start)
                        values.put(Events.DTEND, end)
                        values.put(Events.EVENT_TIMEZONE, if (hasAllDay && allDayVal) "UTC" else TimeZone.getDefault().id)
                    }
                    if (hasAllDay) {
                        values.put(Events.ALL_DAY, if (allDayVal) 1 else 0)
                        if (allDayVal) values.put(Events.EVENT_TIMEZONE, "UTC")
                    }
                    if (req.has("description")) values.put(Events.DESCRIPTION, req.optString("description").trim().take(500))
                    if (req.has("location")) values.put(Events.EVENT_LOCATION, req.optString("location").trim().take(160))
                    if (values.size() == 0) return result.put("status", "error").put("detail", "未提供需要更新的字段")
                    val uri = ContentUris.withAppendedId(Events.CONTENT_URI, eventId)
                    val rows = ctx.contentResolver.update(uri, values, null, null)
                    if (rows <= 0) return result.put("status", "not_found").put("detail", "手机日历里未找到该日程")
                    val nextStart = if (start > 0L) start else req.optString("eventId").substringAfter(":", "0").toLongOrNull() ?: 0L
                    result.put("status", "ok").put("eventId", "$eventId:$nextStart")
                }

                "delete" -> {
                    val eventId = parseBaseEventId(req.optString("eventId"))
                        ?: return result.put("status", "error").put("detail", "事件 ID 无效")
                    val uri = ContentUris.withAppendedId(Events.CONTENT_URI, eventId)
                    val rows = ctx.contentResolver.delete(uri, null, null)
                    if (rows <= 0) return result.put("status", "not_found").put("detail", "手机日历里未找到该日程")
                    result.put("status", "ok").put("eventId", req.optString("eventId"))
                }

                else -> result.put("status", "error").put("detail", "不支持的操作：$op")
            }
        } catch (_: SecurityException) {
            result.put("status", "permission")
        } catch (e: RuntimeException) {
            result.put("status", "error").put("detail", e.message.orEmpty().take(120))
        }
    }
}
