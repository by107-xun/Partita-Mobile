package com.partita.phone

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

object UiIcons {
    enum class Kind {
        CHAT, CHECK_CIRCLE, HOME, SETTINGS,
        MIC, STOP, CAMERA, PLUS, SEND,
        SUN, MOON, HEADPHONES, PIN, ZAP,
        VOLUME_OFF, VOLUME_ON, HEART, SHIELD, REFRESH,
        EYE, PALETTE, IMAGE, LINK, RADAR,
        EDIT, LIST, FILE_TEXT, LOCK, CHECK,
        CLOSE, SPARKLES, SMILE,
        CLOUD, CLOUD_RAIN, CLOUD_SNOW, CLOUD_LIGHTNING,
        BATTERY, BATTERY_CHARGING,
        ARROW_LEFT, TIMER, FLIP_H, SCREEN_ROTATE,
        TARGET, COFFEE, USER, APERTURE, UMBRELLA,
        QR_CODE, SCAN,
    }

    fun drawable(kind: Kind, color: Int, sizePx: Int, strokeDp: Float = 1.8f, density: Float = 2f): Drawable {
        return HairlineIconDrawable(kind, color, sizePx, strokeDp * density)
    }

    private class HairlineIconDrawable(
        private val kind: Kind,
        color: Int,
        private val sizePx: Int,
        strokePx: Float,
    ) : Drawable() {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.STROKE
            strokeWidth = strokePx
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            style = Paint.Style.FILL
        }

        override fun getIntrinsicWidth(): Int = sizePx
        override fun getIntrinsicHeight(): Int = sizePx

        override fun draw(canvas: Canvas) {
            val b = bounds
            val s = minOf(b.width(), b.height()).toFloat().coerceAtLeast(1f) / 24f
            canvas.save()
            canvas.translate(b.left + (b.width() - 24f * s) / 2f, b.top + (b.height() - 24f * s) / 2f)
            canvas.scale(s, s)
            paint.strokeWidth = 1.85f

            when (kind) {
                Kind.CHAT -> {
                    val p = Path().apply {
                        moveTo(21f, 15f)
                        lineTo(21f, 6f)
                        quadTo(21f, 4f, 19f, 4f)
                        lineTo(5f, 4f)
                        quadTo(3f, 4f, 3f, 6f)
                        lineTo(3f, 20f)
                        lineTo(7f, 17f)
                        lineTo(19f, 17f)
                        quadTo(21f, 17f, 21f, 15f)
                        close()
                    }
                    canvas.drawPath(p, paint)
                }
                Kind.CHECK_CIRCLE -> {
                    canvas.drawCircle(12f, 12f, 9f, paint)
                    val p = Path().apply { moveTo(8.5f, 12.2f); lineTo(11f, 14.7f); lineTo(15.8f, 9.6f) }
                    canvas.drawPath(p, paint)
                }
                Kind.HOME -> {
                    val p = Path().apply {
                        moveTo(3.5f, 10.5f); lineTo(12f, 3.5f); lineTo(20.5f, 10.5f)
                        moveTo(5.5f, 9.5f); lineTo(5.5f, 20f); lineTo(18.5f, 20f); lineTo(18.5f, 9.5f)
                        moveTo(9.5f, 20f); lineTo(9.5f, 13.5f); lineTo(14.5f, 13.5f); lineTo(14.5f, 20f)
                    }
                    canvas.drawPath(p, paint)
                }
                Kind.SETTINGS -> {
                    canvas.drawCircle(12f, 12f, 3.2f, paint)
                    canvas.drawCircle(12f, 12f, 7.6f, paint)
                    for (deg in 0 until 360 step 45) {
                        val rad = Math.toRadians(deg.toDouble())
                        val x1 = (12f + 7.6f * kotlin.math.cos(rad)).toFloat()
                        val y1 = (12f + 7.6f * kotlin.math.sin(rad)).toFloat()
                        val x2 = (12f + 9.8f * kotlin.math.cos(rad)).toFloat()
                        val y2 = (12f + 9.8f * kotlin.math.sin(rad)).toFloat()
                        canvas.drawLine(x1, y1, x2, y2, paint)
                    }
                }
                Kind.MIC -> {
                    canvas.drawRoundRect(RectF(9f, 3f, 15f, 13f), 3f, 3f, paint)
                    canvas.drawArc(RectF(6f, 6f, 18f, 16.5f), 10f, 160f, false, paint)
                    canvas.drawLine(12f, 16.5f, 12f, 21f, paint)
                    canvas.drawLine(8.5f, 21f, 15.5f, 21f, paint)
                }
                Kind.STOP -> {
                    canvas.drawRoundRect(RectF(6f, 6f, 18f, 18f), 2.5f, 2.5f, paint)
                }
                Kind.CAMERA -> {
                    val p = Path().apply {
                        moveTo(3f, 8.5f); lineTo(7f, 8.5f); lineTo(9f, 5.5f); lineTo(15f, 5.5f)
                        lineTo(17f, 8.5f); lineTo(21f, 8.5f); lineTo(21f, 19.5f); lineTo(3f, 19.5f); close()
                    }
                    canvas.drawPath(p, paint)
                    canvas.drawCircle(12f, 13.5f, 3.3f, paint)
                }
                Kind.PLUS -> {
                    canvas.drawLine(12f, 5f, 12f, 19f, paint)
                    canvas.drawLine(5f, 12f, 19f, 12f, paint)
                }
                Kind.SEND -> {
                    val p = Path().apply {
                        moveTo(21f, 3f); lineTo(10f, 14f)
                        moveTo(21f, 3f); lineTo(14.5f, 21f); lineTo(10f, 14f); lineTo(3f, 9.5f); close()
                    }
                    canvas.drawPath(p, paint)
                }
                Kind.SUN -> {
                    canvas.drawCircle(12f, 12f, 4f, paint)
                    for (deg in 0 until 360 step 45) {
                        val rad = Math.toRadians(deg.toDouble())
                        val x1 = (12f + 6.8f * kotlin.math.cos(rad)).toFloat()
                        val y1 = (12f + 6.8f * kotlin.math.sin(rad)).toFloat()
                        val x2 = (12f + 9.4f * kotlin.math.cos(rad)).toFloat()
                        val y2 = (12f + 9.4f * kotlin.math.sin(rad)).toFloat()
                        canvas.drawLine(x1, y1, x2, y2, paint)
                    }
                }
                Kind.MOON -> {
                    val p = Path().apply {
                        arcTo(RectF(4f, 4f, 20f, 20f), -65f, 245f, false)
                        arcTo(RectF(8.5f, 2.5f, 21.5f, 15.5f), 115f, -125f, false)
                        close()
                    }
                    canvas.drawPath(p, paint)
                }
                Kind.HEADPHONES -> {
                    canvas.drawArc(RectF(4f, 4f, 20f, 20f), 180f, 180f, false, paint)
                    canvas.drawRoundRect(RectF(3.5f, 12.5f, 7.5f, 19.5f), 2f, 2f, paint)
                    canvas.drawRoundRect(RectF(16.5f, 12.5f, 20.5f, 19.5f), 2f, 2f, paint)
                }
                Kind.PIN -> {
                    val p = Path().apply {
                        moveTo(12f, 17f); lineTo(12f, 22f)
                        moveTo(6f, 14f); lineTo(18f, 14f)
                        moveTo(8f, 14f); lineTo(9f, 6f); lineTo(15f, 6f); lineTo(16f, 14f)
                        moveTo(7.5f, 6f); lineTo(16.5f, 6f)
                    }
                    canvas.drawPath(p, paint)
                }
                Kind.ZAP -> {
                    val p = Path().apply {
                        moveTo(13f, 2.5f); lineTo(4.5f, 13.5f); lineTo(11.5f, 13.5f)
                        lineTo(10.5f, 21.5f); lineTo(19.5f, 10.5f); lineTo(12.5f, 10.5f); close()
                    }
                    canvas.drawPath(p, paint)
                }
                Kind.VOLUME_OFF -> {
                    val p = Path().apply {
                        moveTo(3f, 9f); lineTo(7.5f, 9f); lineTo(12f, 5f); lineTo(12f, 19f); lineTo(7.5f, 15f); lineTo(3f, 15f); close()
                        moveTo(16f, 9.5f); lineTo(21f, 14.5f)
                        moveTo(21f, 9.5f); lineTo(16f, 14.5f)
                    }
                    canvas.drawPath(p, paint)
                }
                Kind.VOLUME_ON -> {
                    val p = Path().apply {
                        moveTo(3f, 9f); lineTo(7.5f, 9f); lineTo(12f, 5f); lineTo(12f, 19f); lineTo(7.5f, 15f); lineTo(3f, 15f); close()
                    }
                    canvas.drawPath(p, paint)
                    canvas.drawArc(RectF(13f, 8.5f, 17.5f, 15.5f), -50f, 100f, false, paint)
                    canvas.drawArc(RectF(14.5f, 6f, 21f, 18f), -50f, 100f, false, paint)
                }
                Kind.HEART -> {
                    val p = Path().apply {
                        moveTo(12f, 20f)
                        cubicTo(4f, 14.5f, 3f, 8.5f, 7f, 5.5f)
                        cubicTo(9.5f, 3.8f, 12f, 6.2f, 12f, 7.6f)
                        cubicTo(12f, 6.2f, 14.5f, 3.8f, 17f, 5.5f)
                        cubicTo(21f, 8.5f, 20f, 14.5f, 12f, 20f)
                        close()
                    }
                    canvas.drawPath(p, paint)
                }
                Kind.SHIELD -> {
                    val p = Path().apply {
                        moveTo(12f, 3f); lineTo(19.5f, 6f); lineTo(19.5f, 12f)
                        cubicTo(19.5f, 16.5f, 16.2f, 19.6f, 12f, 21f)
                        cubicTo(7.8f, 19.6f, 4.5f, 16.5f, 4.5f, 12f)
                        lineTo(4.5f, 6f); close()
                    }
                    canvas.drawPath(p, paint)
                }
                Kind.REFRESH -> {
                    canvas.drawArc(RectF(4.5f, 4.5f, 19.5f, 19.5f), 25f, 285f, false, paint)
                    val p = Path().apply { moveTo(18.5f, 4.5f); lineTo(19.5f, 9f); lineTo(15f, 8.8f) }
                    canvas.drawPath(p, paint)
                }
                Kind.EYE -> {
                    val p = Path().apply {
                        moveTo(2.5f, 12f)
                        cubicTo(5.2f, 7f, 8.4f, 5.5f, 12f, 5.5f)
                        cubicTo(15.6f, 5.5f, 18.8f, 7f, 21.5f, 12f)
                        cubicTo(18.8f, 17f, 15.6f, 18.5f, 12f, 18.5f)
                        cubicTo(8.4f, 18.5f, 5.2f, 17f, 2.5f, 12f)
                        close()
                    }
                    canvas.drawPath(p, paint)
                    canvas.drawCircle(12f, 12f, 2.8f, paint)
                }
                Kind.PALETTE -> {
                    val p = Path().apply {
                        arcTo(RectF(3f, 3f, 21f, 21f), 90f, 270f, false)
                        cubicTo(21f, 14.5f, 19f, 15.5f, 17f, 15.5f)
                        lineTo(15.2f, 15.5f)
                        cubicTo(13.8f, 15.5f, 13.2f, 16.5f, 13.8f, 17.8f)
                        cubicTo(14.3f, 19.1f, 13.5f, 21f, 12f, 21f)
                    }
                    canvas.drawPath(p, paint)
                    canvas.drawCircle(8.5f, 10f, 1.15f, dotPaint)
                    canvas.drawCircle(12f, 7.2f, 1.15f, dotPaint)
                    canvas.drawCircle(16f, 9.5f, 1.15f, dotPaint)
                    canvas.drawCircle(8f, 14.2f, 1.15f, dotPaint)
                }
                Kind.IMAGE -> {
                    canvas.drawRoundRect(RectF(3.5f, 4.5f, 20.5f, 19.5f), 2.5f, 2.5f, paint)
                    canvas.drawCircle(9f, 9.5f, 1.5f, paint)
                    val p = Path().apply {
                        moveTo(20.5f, 15.5f); lineTo(15.5f, 10.8f); lineTo(7.5f, 19.5f)
                    }
                    canvas.drawPath(p, paint)
                }
                Kind.LINK -> {
                    val p1 = Path().apply {
                        moveTo(10f, 13.5f)
                        cubicTo(11.6f, 15.1f, 14.2f, 15.1f, 15.8f, 13.5f)
                        lineTo(18.5f, 10.8f)
                        cubicTo(20.1f, 9.2f, 20.1f, 6.6f, 18.5f, 5f)
                        cubicTo(16.9f, 3.4f, 14.3f, 3.4f, 12.7f, 5f)
                        lineTo(11.3f, 6.4f)
                    }
                    val p2 = Path().apply {
                        moveTo(14f, 10.5f)
                        cubicTo(12.4f, 8.9f, 9.8f, 8.9f, 8.2f, 10.5f)
                        lineTo(5.5f, 13.2f)
                        cubicTo(3.9f, 14.8f, 3.9f, 17.4f, 5.5f, 19f)
                        cubicTo(7.1f, 20.6f, 9.7f, 20.6f, 11.3f, 19f)
                        lineTo(12.7f, 17.6f)
                    }
                    canvas.drawPath(p1, paint)
                    canvas.drawPath(p2, paint)
                }
                Kind.RADAR -> {
                    canvas.drawCircle(12f, 12f, 1.7f, dotPaint)
                    canvas.drawArc(RectF(7f, 7f, 17f, 17f), -42f, 84f, false, paint)
                    canvas.drawArc(RectF(7f, 7f, 17f, 17f), 138f, 84f, false, paint)
                    canvas.drawArc(RectF(3.5f, 3.5f, 20.5f, 20.5f), -45f, 90f, false, paint)
                    canvas.drawArc(RectF(3.5f, 3.5f, 20.5f, 20.5f), 135f, 90f, false, paint)
                }
                Kind.EDIT -> {
                    val p = Path().apply {
                        moveTo(11f, 4.5f); lineTo(5.5f, 4.5f)
                        quadTo(4f, 4.5f, 4f, 6f); lineTo(4f, 18.5f)
                        quadTo(4f, 20f, 5.5f, 20f); lineTo(18f, 20f)
                        quadTo(19.5f, 20f, 19.5f, 18.5f); lineTo(19.5f, 13f)
                    }
                    canvas.drawPath(p, paint)
                    val pen = Path().apply {
                        moveTo(17.5f, 3.8f); lineTo(20.2f, 6.5f); lineTo(12.2f, 14.5f)
                        lineTo(9f, 15f); lineTo(9.5f, 11.8f); close()
                    }
                    canvas.drawPath(pen, paint)
                }
                Kind.LIST -> {
                    canvas.drawLine(8.5f, 6.5f, 20f, 6.5f, paint)
                    canvas.drawLine(8.5f, 12f, 20f, 12f, paint)
                    canvas.drawLine(8.5f, 17.5f, 20f, 17.5f, paint)
                    canvas.drawCircle(4.8f, 6.5f, 1.1f, dotPaint)
                    canvas.drawCircle(4.8f, 12f, 1.1f, dotPaint)
                    canvas.drawCircle(4.8f, 17.5f, 1.1f, dotPaint)
                }
                Kind.FILE_TEXT -> {
                    val p = Path().apply {
                        moveTo(6f, 3.5f); lineTo(14.5f, 3.5f); lineTo(18.5f, 7.5f)
                        lineTo(18.5f, 20.5f); lineTo(6f, 20.5f); close()
                        moveTo(14f, 3.5f); lineTo(14f, 8f); lineTo(18.5f, 8f)
                    }
                    canvas.drawPath(p, paint)
                    canvas.drawLine(9f, 12.5f, 15.5f, 12.5f, paint)
                    canvas.drawLine(9f, 16f, 14f, 16f, paint)
                }
                Kind.LOCK -> {
                    canvas.drawRoundRect(RectF(4.5f, 10.5f, 19.5f, 20.5f), 2.5f, 2.5f, paint)
                    val arc = Path().apply {
                        moveTo(8f, 10.5f); lineTo(8f, 7.5f)
                        arcTo(RectF(8f, 3.5f, 16f, 11.5f), 180f, 180f, false)
                        lineTo(16f, 10.5f)
                    }
                    canvas.drawPath(arc, paint)
                }
                Kind.CHECK -> {
                    val p = Path().apply { moveTo(5.5f, 12.5f); lineTo(10f, 17f); lineTo(18.5f, 7.5f) }
                    canvas.drawPath(p, paint)
                }
                Kind.CLOSE -> {
                    canvas.drawLine(6.5f, 6.5f, 17.5f, 17.5f, paint)
                    canvas.drawLine(17.5f, 6.5f, 6.5f, 17.5f, paint)
                }
                Kind.SPARKLES -> {
                    val p = Path().apply {
                        moveTo(12f, 2.5f)
                        cubicTo(12.6f, 8.2f, 15.8f, 11.4f, 21.5f, 12f)
                        cubicTo(15.8f, 12.6f, 12.6f, 15.8f, 12f, 21.5f)
                        cubicTo(11.4f, 15.8f, 8.2f, 12.6f, 2.5f, 12f)
                        cubicTo(8.2f, 11.4f, 11.4f, 8.2f, 12f, 2.5f)
                        close()
                    }
                    canvas.drawPath(p, paint)
                }
                Kind.SMILE -> {
                    canvas.drawCircle(12f, 12f, 9f, paint)
                    canvas.drawArc(RectF(7.8f, 8.5f, 16.2f, 16.2f), 20f, 140f, false, paint)
                    canvas.drawCircle(9.2f, 9.6f, 1.05f, dotPaint)
                    canvas.drawCircle(14.8f, 9.6f, 1.05f, dotPaint)
                }
                Kind.CLOUD -> {
                    val p = Path().apply {
                        moveTo(7.2f, 18.2f)
                        lineTo(17.5f, 18.2f)
                        cubicTo(20.1f, 18.2f, 21.5f, 16.3f, 21.5f, 14.1f)
                        cubicTo(21.5f, 11.9f, 19.7f, 10.2f, 17.5f, 10.2f)
                        cubicTo(17.1f, 7.1f, 14.5f, 5.2f, 11.4f, 5.2f)
                        cubicTo(8.1f, 5.2f, 5.6f, 7.7f, 5.5f, 10.9f)
                        cubicTo(3.7f, 11.4f, 2.5f, 12.9f, 2.5f, 14.7f)
                        cubicTo(2.5f, 16.7f, 4.4f, 18.2f, 7.2f, 18.2f)
                        close()
                    }
                    canvas.drawPath(p, paint)
                }
                Kind.CLOUD_RAIN -> {
                    val p = Path().apply {
                        moveTo(7.2f, 15.2f)
                        lineTo(17.5f, 15.2f)
                        cubicTo(19.9f, 15.2f, 21.2f, 13.6f, 21.2f, 11.7f)
                        cubicTo(21.2f, 9.8f, 19.6f, 8.3f, 17.6f, 8.3f)
                        cubicTo(17.2f, 5.5f, 14.7f, 3.8f, 11.7f, 3.8f)
                        cubicTo(8.6f, 3.8f, 6.2f, 6.1f, 6.0f, 9.0f)
                        cubicTo(4.2f, 9.4f, 3.0f, 10.8f, 3.0f, 12.3f)
                        cubicTo(3.0f, 14.0f, 4.7f, 15.2f, 7.2f, 15.2f)
                        close()
                    }
                    canvas.drawPath(p, paint)
                    canvas.drawLine(8.5f, 18.2f, 7.5f, 20.6f, paint)
                    canvas.drawLine(12.5f, 18.2f, 11.5f, 20.6f, paint)
                    canvas.drawLine(16.5f, 18.2f, 15.5f, 20.6f, paint)
                }
                Kind.CLOUD_SNOW -> {
                    val p = Path().apply {
                        moveTo(7.2f, 15.2f)
                        lineTo(17.5f, 15.2f)
                        cubicTo(19.9f, 15.2f, 21.2f, 13.6f, 21.2f, 11.7f)
                        cubicTo(21.2f, 9.8f, 19.6f, 8.3f, 17.6f, 8.3f)
                        cubicTo(17.2f, 5.5f, 14.7f, 3.8f, 11.7f, 3.8f)
                        cubicTo(8.6f, 3.8f, 6.2f, 6.1f, 6.0f, 9.0f)
                        cubicTo(4.2f, 9.4f, 3.0f, 10.8f, 3.0f, 12.3f)
                        cubicTo(3.0f, 14.0f, 4.7f, 15.2f, 7.2f, 15.2f)
                        close()
                    }
                    canvas.drawPath(p, paint)
                    canvas.drawCircle(8.2f, 19.2f, 1.15f, dotPaint)
                    canvas.drawCircle(12.2f, 19.8f, 1.15f, dotPaint)
                    canvas.drawCircle(16.2f, 19.2f, 1.15f, dotPaint)
                }
                Kind.CLOUD_LIGHTNING -> {
                    val p = Path().apply {
                        moveTo(7.2f, 15.0f)
                        lineTo(17.5f, 15.0f)
                        cubicTo(19.9f, 15.0f, 21.2f, 13.4f, 21.2f, 11.5f)
                        cubicTo(21.2f, 9.6f, 19.6f, 8.1f, 17.6f, 8.1f)
                        cubicTo(17.2f, 5.3f, 14.7f, 3.6f, 11.7f, 3.6f)
                        cubicTo(8.6f, 3.6f, 6.2f, 5.9f, 6.0f, 8.8f)
                        cubicTo(4.2f, 9.2f, 3.0f, 10.6f, 3.0f, 12.1f)
                        cubicTo(3.0f, 13.8f, 4.7f, 15.0f, 7.2f, 15.0f)
                        close()
                    }
                    canvas.drawPath(p, paint)
                    val bolt = Path().apply {
                        moveTo(13.2f, 15.0f); lineTo(10.6f, 18.4f); lineTo(13.0f, 18.4f); lineTo(11.4f, 21.5f)
                    }
                    canvas.drawPath(bolt, paint)
                }
                Kind.BATTERY -> {
                    canvas.drawRoundRect(RectF(2.5f, 7f, 19f, 17f), 2.2f, 2.2f, paint)
                    canvas.drawLine(21.5f, 10f, 21.5f, 14f, paint)
                }
                Kind.BATTERY_CHARGING -> {
                    canvas.drawRoundRect(RectF(2.5f, 7f, 19f, 17f), 2.2f, 2.2f, paint)
                    canvas.drawLine(21.5f, 10f, 21.5f, 14f, paint)
                    val bolt = Path().apply {
                        moveTo(11.6f, 9.2f); lineTo(9.4f, 12.2f); lineTo(11.6f, 12.2f); lineTo(10.2f, 15.0f)
                    }
                    canvas.drawPath(bolt, paint)
                }
                Kind.ARROW_LEFT -> {
                    canvas.drawLine(19f, 12f, 5.5f, 12f, paint)
                    val head = Path().apply {
                        moveTo(11.5f, 6f); lineTo(5.5f, 12f); lineTo(11.5f, 18f)
                    }
                    canvas.drawPath(head, paint)
                }
                Kind.TIMER -> {
                    canvas.drawLine(9.5f, 3f, 14.5f, 3f, paint)
                    canvas.drawCircle(12f, 13.5f, 7.2f, paint)
                    canvas.drawLine(12f, 13.5f, 15.2f, 10.3f, paint)
                }
                Kind.FLIP_H -> {
                    canvas.drawLine(12f, 4f, 12f, 20f, paint)
                    val left = Path().apply { moveTo(9f, 7.5f); lineTo(4f, 16.5f); lineTo(9f, 16.5f); close() }
                    val right = Path().apply { moveTo(15f, 7.5f); lineTo(20f, 16.5f); lineTo(15f, 16.5f); close() }
                    canvas.drawPath(left, paint)
                    canvas.drawPath(right, paint)
                }
                Kind.SCREEN_ROTATE -> {
                    canvas.drawRoundRect(RectF(6f, 4.5f, 18f, 19.5f), 2.2f, 2.2f, paint)
                    canvas.drawLine(10.5f, 16.8f, 13.5f, 16.8f, paint)
                    canvas.drawArc(RectF(2.8f, 2.8f, 21.2f, 21.2f), -35f, 65f, false, paint)
                }
                Kind.TARGET -> {
                    canvas.drawCircle(12f, 12f, 7.8f, paint)
                    canvas.drawCircle(12f, 12f, 3.2f, paint)
                    canvas.drawLine(12f, 2.5f, 12f, 5.2f, paint)
                    canvas.drawLine(12f, 18.8f, 12f, 21.5f, paint)
                    canvas.drawLine(2.5f, 12f, 5.2f, 12f, paint)
                    canvas.drawLine(18.8f, 12f, 21.5f, 12f, paint)
                }
                Kind.COFFEE -> {
                    val cup = Path().apply {
                        moveTo(4.5f, 9f); lineTo(16.5f, 9f); lineTo(15.5f, 16.5f)
                        quadTo(15.1f, 19f, 12.6f, 19f); lineTo(8.4f, 19f)
                        quadTo(5.9f, 19f, 5.5f, 16.5f); close()
                    }
                    canvas.drawPath(cup, paint)
                    canvas.drawArc(RectF(14.5f, 10f, 20f, 15.5f), -85f, 175f, false, paint)
                    canvas.drawLine(8.2f, 4.5f, 8.2f, 6.8f, paint)
                    canvas.drawLine(12.2f, 4.0f, 12.2f, 6.8f, paint)
                }
                Kind.USER -> {
                    canvas.drawCircle(12f, 8f, 3.6f, paint)
                    val body = Path().apply {
                        moveTo(5f, 20f)
                        cubicTo(5f, 15.6f, 8.1f, 13.8f, 12f, 13.8f)
                        cubicTo(15.9f, 13.8f, 19f, 15.6f, 19f, 20f)
                    }
                    canvas.drawPath(body, paint)
                }
                Kind.APERTURE -> {
                    canvas.drawCircle(12f, 12f, 8.6f, paint)
                    canvas.drawLine(14.3f, 8f, 20f, 12f, paint)
                    canvas.drawLine(9.7f, 8f, 15.5f, 4.2f, paint)
                    canvas.drawLine(7.5f, 12f, 9.7f, 5.2f, paint)
                    canvas.drawLine(9.7f, 16f, 4f, 12f, paint)
                    canvas.drawLine(14.3f, 16f, 8.5f, 19.8f, paint)
                    canvas.drawLine(16.5f, 12f, 14.3f, 18.8f, paint)
                }
                Kind.UMBRELLA -> {
                    canvas.drawArc(RectF(3.5f, 5f, 20.5f, 21f), 180f, 180f, true, paint)
                    canvas.drawLine(12f, 3.2f, 12f, 5f, paint)
                    canvas.drawLine(12f, 13f, 12f, 19f, paint)
                    canvas.drawArc(RectF(12f, 17.5f, 15.5f, 21f), 0f, 180f, false, paint)
                }
                Kind.QR_CODE -> {
                    canvas.drawRoundRect(RectF(3.5f, 3.5f, 9.5f, 9.5f), 1.2f, 1.2f, paint)
                    canvas.drawRoundRect(RectF(14.5f, 3.5f, 20.5f, 9.5f), 1.2f, 1.2f, paint)
                    canvas.drawRoundRect(RectF(3.5f, 14.5f, 9.5f, 20.5f), 1.2f, 1.2f, paint)
                    canvas.drawCircle(6.5f, 6.5f, 0.9f, dotPaint)
                    canvas.drawCircle(17.5f, 6.5f, 0.9f, dotPaint)
                    canvas.drawCircle(6.5f, 17.5f, 0.9f, dotPaint)
                    canvas.drawLine(14.5f, 14.5f, 17.2f, 14.5f, paint)
                    canvas.drawLine(14.5f, 14.5f, 14.5f, 17.2f, paint)
                    canvas.drawLine(17.2f, 17.2f, 20.5f, 17.2f, paint)
                    canvas.drawLine(20.5f, 14.5f, 20.5f, 20.5f, paint)
                    canvas.drawLine(14.5f, 20.5f, 18.2f, 20.5f, paint)
                }
                Kind.SCAN -> {
                    val p = Path().apply {
                        moveTo(3.5f, 8f); lineTo(3.5f, 5f); quadTo(3.5f, 3.5f, 5f, 3.5f); lineTo(8f, 3.5f)
                        moveTo(16f, 3.5f); lineTo(19f, 3.5f); quadTo(20.5f, 3.5f, 20.5f, 5f); lineTo(20.5f, 8f)
                        moveTo(20.5f, 16f); lineTo(20.5f, 19f); quadTo(20.5f, 20.5f, 19f, 20.5f); lineTo(16f, 20.5f)
                        moveTo(8f, 20.5f); lineTo(5f, 20.5f); quadTo(3.5f, 20.5f, 3.5f, 19f); lineTo(3.5f, 16f)
                        moveTo(5.5f, 12f); lineTo(18.5f, 12f)
                    }
                    canvas.drawPath(p, paint)
                }
            }
            canvas.restore()
        }

        override fun setAlpha(alpha: Int) {
            paint.alpha = alpha
            dotPaint.alpha = alpha
        }

        override fun setColorFilter(cf: ColorFilter?) {
            paint.colorFilter = cf
            dotPaint.colorFilter = cf
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
    }
}
