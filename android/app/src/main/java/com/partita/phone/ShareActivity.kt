package com.partita.phone

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.Toast
import java.io.ByteArrayOutputStream
import java.text.SimpleDateFormat
import java.util.Locale

class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent?.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true && extraStream() == null) {
            val sharedText = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
            val sharedSubject = intent.getStringExtra(Intent.EXTRA_SUBJECT)?.trim().orEmpty()
            if (sharedText.isEmpty() && sharedSubject.isEmpty()) {
                done("分享的文字是空的")
                return
            }
            val origin = try { referrer?.host.orEmpty() } catch (_: Exception) { "" }
            NoteStore.saveLocal(
                ctx = this,
                title = sharedSubject,
                body = sharedText.ifEmpty { sharedSubject },
                domain = "life",
                localOnly = true,
                source = "share",
                originApp = origin,
            )
            done("已记进桌宠便签（🔒 仅本机）")
            return
        }
        if (Pairing.load(this) == null) { done("还没配对，先打开桌宠 App 扫码"); return }
        val uris = when (intent?.action) {
            Intent.ACTION_SEND -> listOfNotNull(extraStream())
            Intent.ACTION_SEND_MULTIPLE -> extraStreams()
            else -> emptyList()
        }
        if (uris.isEmpty()) { done("没有能送的东西"); return }
        Thread {
            val outbox = Outbox(this)
            var ok = 0
            var why = ""
            val receivedAt = System.currentTimeMillis()
            val batchGroupId = if (uris.size > 1) {
                "sh_${receivedAt.toString(36)}_${(Math.random() * 1e6).toInt()}"
            } else {
                null
            }
            for (u in uris) {
                val mime = contentResolver.getType(u) ?: intent.type ?: "application/octet-stream"
                val isImage = mime.startsWith("image/")
                val name = nameOf(u)
                val (capturedAt, timeBasis) = if (isImage) readCaptureTime(u) else (null to "received")
                val err = if (isImage) {
                    val shrunk = shrinkSharedImage(u)
                    if (shrunk != null) {
                        outbox.addFile(
                            kind = "photo",
                            name = name.substringBeforeLast('.') + ".jpg",
                            mime = "image/jpeg",
                            src = shrunk.inputStream(),
                            at = receivedAt,
                            origin = "share",
                            capturedAt = capturedAt,
                            timeBasis = timeBasis,
                            groupId = batchGroupId,
                        )
                    } else {
                        val input = try { contentResolver.openInputStream(u) } catch (_: Exception) { null }
                        if (input == null) "读不出来" else outbox.addFile(
                            kind = "photo",
                            name = name,
                            mime = mime,
                            src = input,
                            at = receivedAt,
                            origin = "share",
                            capturedAt = capturedAt,
                            timeBasis = timeBasis,
                            groupId = batchGroupId,
                        )
                    }
                } else {
                    val input = try { contentResolver.openInputStream(u) } catch (_: Exception) { null }
                    if (input == null) "读不出来" else outbox.addFile(
                        kind = "file",
                        name = name,
                        mime = mime,
                        src = input,
                        at = receivedAt,
                        origin = "share",
                        timeBasis = "received",
                        groupId = batchGroupId,
                    )
                }
                if (err == null) ok++ else { why = err; android.util.Log.w("Partita", "分享：一个没收（$err）") }
            }
            val kicked = try {
                PhoneService.start(this, PhoneService.ACTION_KICK)
                true
            } catch (_: Exception) {
                PhoneService.pokeSender(this)
                false
            }
            runOnUiThread {
                val msg = when {
                    ok != uris.size -> "有 ${uris.size - ok} 个没收：$why"
                    kicked -> "交给桌宠了"
                    else -> "已收进发件箱，打开桌宠 App 后立即送出"
                }
                done(msg)
            }
        }.start()
    }

    private fun readCaptureTime(u: Uri): Pair<Long?, String> {
        try {
            contentResolver.query(u, arrayOf(MediaStore.Images.Media.DATE_TAKEN), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    val ms = c.getLong(0)
                    if (ms > 946_684_800_000L) return ms to "mediastore"
                }
            }
        } catch (_: Exception) { }
        try {
            contentResolver.openInputStream(u)?.use { input ->
                val exif = ExifInterface(input)
                val raw = exif.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME_DIGITIZED)
                    ?: exif.getAttribute(ExifInterface.TAG_DATETIME)
                if (!raw.isNullOrBlank()) {
                    val ms = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).parse(raw.trim())?.time
                    if (ms != null && ms > 946_684_800_000L) return ms to "exif"
                }
            }
        } catch (_: Exception) { }
        return null to "unknown"
    }

    private fun shrinkSharedImage(u: Uri): ByteArray? = if (Build.VERSION.SDK_INT < 28) null else try {
        val src = ImageDecoder.createSource(contentResolver, u)
        val bmp = ImageDecoder.decodeBitmap(src) { dec, info, _ ->
            val w = info.size.width; val h = info.size.height
            val scale = minOf(1.0, 1600.0 / maxOf(w, h))
            dec.setTargetSize(maxOf(1, (w * scale).toInt()), maxOf(1, (h * scale).toInt()))
            dec.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        }
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.JPEG, 85, out)
        bmp.recycle()
        out.toByteArray()
    } catch (_: Exception) { null }

    @Suppress("DEPRECATION")
    private fun extraStream(): Uri? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java) else intent.getParcelableExtra(Intent.EXTRA_STREAM)

    @Suppress("DEPRECATION")
    private fun extraStreams(): List<Uri> =
        (if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java) else intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)) ?: emptyList()

    private fun nameOf(u: Uri): String = try {
        contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: u.lastPathSegment ?: "文件"
    } catch (e: Exception) { "文件" }

    private fun done(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        finish()
    }
}
