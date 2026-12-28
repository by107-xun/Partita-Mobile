package com.partita.phone

import android.content.Context
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import java.io.File
import java.io.FileOutputStream

object PhoneTheme {
    private const val PREFS = "partita_ui_prefs_v1"
    private const val KEY_MODE = "theme_mode"
    private const val KEY_ACCENT = "accent_id"
    private const val KEY_BG_MODE = "chat_bg_mode"
    private const val KEY_BG_DIM = "chat_bg_dim"

    data class AccentPreset(val id: String, val label: String, val darkColor: Int, val lightColor: Int)

    val ACCENTS = listOf(
        AccentPreset("brass", "暖铜", 0xFFD9A86C.toInt(), 0xFFB87D3B.toInt()),
        AccentPreset("celadon", "青瓷", 0xFF63B8A6.toInt(), 0xFF2D8A78.toInt()),
        AccentPreset("sakura", "樱雾", 0xFFD98C9F.toInt(), 0xFFB85B74.toInt()),
        AccentPreset("mist", "雾蓝", 0xFF7DA6D9.toInt(), 0xFF3D6FA8.toInt()),
        AccentPreset("sage", "鼠尾草", 0xFF8DB584.toInt(), 0xFF4E7F47.toInt()),
        AccentPreset("stone", "暖石", 0xFFC5B9A8.toInt(), 0xFF6E655A.toInt()),
    )

    data class Palette(
        val isDark: Boolean,
        val canvas: Int,
        val surface: Int,
        val elevated: Int,
        val border: Int,
        val textPrimary: Int,
        val textSecondary: Int,
        val textMuted: Int,
        val accent: Int,
        val accentSoft: Int,
        val ctaBg: Int,
        val ctaInk: Int,
        val userBubbleBg: Int,
        val petBubbleBg: Int,
        val ok: Int,
        val warn: Int,
        val err: Int,
    )

    fun mode(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODE, "dark") ?: "dark"

    fun setMode(ctx: Context, mode: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_MODE, mode).apply()
    }

    fun accentId(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_ACCENT, "brass") ?: "brass"

    fun setAccentId(ctx: Context, id: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_ACCENT, id).apply()
    }

    fun bgMode(ctx: Context): String =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_BG_MODE, "pet") ?: "pet"

    fun setBgMode(ctx: Context, m: String) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_BG_MODE, m).apply()
    }

    fun bgDimPct(ctx: Context): Int =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_BG_DIM, 24).coerceIn(5, 70)

    fun setBgDimPct(ctx: Context, pct: Int) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putInt(KEY_BG_DIM, pct.coerceIn(5, 70)).apply()
    }

    fun isDarkResolved(ctx: Context): Boolean {
        return when (mode(ctx)) {
            "light" -> false
            "auto" -> (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
            else -> true
        }
    }

    fun toggleQuick(ctx: Context) {
        setMode(ctx, if (isDarkResolved(ctx)) "light" else "dark")
    }

    fun palette(ctx: Context): Palette {
        val dark = isDarkResolved(ctx)
        val preset = ACCENTS.find { it.id == accentId(ctx) } ?: ACCENTS.first()
        val accent = if (dark) preset.darkColor else preset.lightColor
        val accentSoft = Color.argb(if (dark) 44 else 32, Color.red(accent), Color.green(accent), Color.blue(accent))
        return if (dark) {
            Palette(
                isDark = true,
                canvas = 0xFF0E1014.toInt(),
                surface = 0xFF16181E.toInt(),
                elevated = 0xFF1E212A.toInt(),
                border = 0xFF282C38.toInt(),
                textPrimary = 0xFFF2F0EC.toInt(),
                textSecondary = 0xFFA6A29A.toInt(),
                textMuted = 0xFF76736C.toInt(),
                accent = accent,
                accentSoft = accentSoft,
                ctaBg = 0xFFF2F0EC.toInt(),
                ctaInk = 0xFF101216.toInt(),
                userBubbleBg = Color.argb(235, Color.red(accent), Color.green(accent), Color.blue(accent)),
                petBubbleBg = 0xE61A1D25.toInt(),
                ok = 0xFF5BC493.toInt(),
                warn = 0xFFE0A958.toInt(),
                err = 0xFFE06C75.toInt(),
            )
        } else {
            Palette(
                isDark = false,
                canvas = 0xFFF5F2EC.toInt(),
                surface = 0xFFFFFFFF.toInt(),
                elevated = 0xFFEFECE5.toInt(),
                border = 0xFFDDD7CC.toInt(),
                textPrimary = 0xFF1A1B20.toInt(),
                textSecondary = 0xFF5C5952.toInt(),
                textMuted = 0xFF8A857C.toInt(),
                accent = accent,
                accentSoft = accentSoft,
                ctaBg = 0xFF1A1B20.toInt(),
                ctaInk = 0xFFFAF8F4.toInt(),
                userBubbleBg = accent,
                petBubbleBg = 0xF2FFFFFF.toInt(),
                ok = 0xFF258A5F.toInt(),
                warn = 0xFFB57724.toInt(),
                err = 0xFFC44752.toInt(),
            )
        }
    }

    fun roundBg(fill: Int, stroke: Int = 0, radiusDp: Float = 14f, density: Float = 2f, strokePx: Int = 2) =
        GradientDrawable().apply {
            setColor(fill)
            if (stroke != 0) setStroke(strokePx, stroke)
            cornerRadius = radiusDp * density
        }

    fun rippleRoundBg(
        fill: Int,
        rippleColor: Int,
        stroke: Int = 0,
        radiusDp: Float = 14f,
        density: Float = 2f,
        strokePx: Int = 2,
    ): Drawable {
        val content = if (fill != 0 || stroke != 0) roundBg(fill, stroke, radiusDp, density, strokePx) else null
        val mask = roundBg(Color.WHITE, 0, radiusDp, density, 0)
        return RippleDrawable(ColorStateList.valueOf(rippleColor), content, mask)
    }

    fun customBgFile(ctx: Context): File = File(ctx.filesDir, "chat_bg_custom.jpg")

    fun hasCustomBg(ctx: Context): Boolean = customBgFile(ctx).let { it.exists() && it.length() > 0 }

    fun loadCustomBgBitmap(ctx: Context): Bitmap? {
        val f = customBgFile(ctx)
        if (!f.exists() || f.length() <= 0) return null
        return try {
            BitmapFactory.decodeFile(f.absolutePath)
        } catch (_: Throwable) {
            null
        }
    }

    fun saveCustomBgFromUri(ctx: Context, uri: Uri): Boolean {
        return try {
            val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return false
            if (bytes.isEmpty()) return false
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            val maxEdge = 1440
            var sample = 1
            while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxEdge * 2) sample *= 2
            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return false
            val rot = try {
                val exif = android.media.ExifInterface(java.io.ByteArrayInputStream(bytes))
                when (exif.getAttributeInt(android.media.ExifInterface.TAG_ORIENTATION, android.media.ExifInterface.ORIENTATION_NORMAL)) {
                    android.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    android.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    android.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
            } catch (_: Throwable) { 0f }
            val longSide = maxOf(raw.width, raw.height)
            val scale = if (longSide > maxEdge) maxEdge.toFloat() / longSide else 1f
            val finalBmp = if (rot != 0f || scale < 1f) {
                val m = android.graphics.Matrix().apply {
                    if (scale < 1f) postScale(scale, scale)
                    if (rot != 0f) postRotate(rot)
                }
                Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true).also {
                    if (it !== raw) raw.recycle()
                }
            } else raw
            FileOutputStream(customBgFile(ctx)).use { out ->
                finalBmp.compress(Bitmap.CompressFormat.JPEG, 86, out)
            }
            finalBmp.recycle()
            setBgMode(ctx, "image")
            true
        } catch (_: Throwable) {
            false
        }
    }

    fun clearCustomBg(ctx: Context) {
        try { customBgFile(ctx).delete() } catch (_: Throwable) {}
        if (bgMode(ctx) == "image") setBgMode(ctx, "pet")
    }
}
