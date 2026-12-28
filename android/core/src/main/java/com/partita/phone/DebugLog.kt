package com.partita.phone

import android.content.Context
import android.util.Log
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

object DebugLog {
    private const val TAG = "Partita"
    private const val MAX = 200 * 1024
    @Volatile private var file: File? = null
    private val fmtLock = Any()
    private val fmt = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)
    private val ioExec = ThreadPoolExecutor(
        1,
        1,
        30L,
        TimeUnit.SECONDS,
        ArrayBlockingQueue(256),
        { r -> Thread(r, "partita-debuglog").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardOldestPolicy(),
    )

    fun init(ctx: Context) { file = File(ctx.filesDir, "debug.log") }

    fun i(msg: String) {
        Log.i(TAG, msg)
        val f = file ?: return
        val stamp = synchronized(fmtLock) { fmt.format(Date()) }
        val line = "$stamp $msg\n"
        try {
            ioExec.execute {
                try {
                    if (f.length() > MAX) {
                        val t = f.readText()
                        f.writeText(t.substring(t.length / 2))
                    }
                    f.appendText(line)
                } catch (_: Exception) { }
            }
        } catch (_: Exception) { }
    }
}
