package com.partita.phone

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.util.Log

class MicHub(
    private val onFrame: (ShortArray) -> Unit,
    private val onError: ((String) -> Unit)? = null,
) {
    companion object {
        private const val TAG = "Partita"
        const val RATE = 16000
        const val FRAME = 1600
        private const val MAX_CONSEC_READ_ERRORS = 15
    }

    @Volatile var running = false; private set
    @Volatile var lastError = ""; private set
    private var rec: AudioRecord? = null
    private var thread: Thread? = null

    @SuppressLint("MissingPermission")
    @Synchronized fun ensure(): String? {
        if (running) return null
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = try {
            AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, FRAME * 8))
        } catch (e: Exception) { lastError = "麦克风打不开"; Log.w(TAG, "麦克风打不开", e); return lastError }
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); lastError = "麦克风打不开（可能被别的 App 占着）"; return lastError }
        try { r.startRecording() } catch (e: Exception) { r.release(); lastError = "麦克风开不了：${e.message}"; return lastError }
        if (r.recordingState != AudioRecord.RECORDSTATE_RECORDING) { r.release(); lastError = "麦克风开不了（App 不在前台时安卓不许开）"; return lastError }
        lastError = ""
        rec = r
        running = true
        thread = Thread({ loop(r) }, "mic").also { it.start() }
        return null
    }

    @Synchronized fun release() {
        if (!running && rec == null) return
        running = false
        val r = rec
        val t = thread
        rec = null
        thread = null
        try { r?.stop() } catch (_: Exception) { }
        if (t != null && t !== Thread.currentThread()) {
            t.interrupt()
            try { t.join(450) } catch (_: InterruptedException) { }
        }
        try { r?.release() } catch (_: Exception) { }
    }

    private fun loop(r: AudioRecord) {
        var consecErrors = 0
        val buf = ShortArray(FRAME)
        while (running) {
            var n = 0
            while (n < FRAME && running) {
                val got = try { r.read(buf, n, FRAME - n) } catch (_: Exception) { -1 }
                if (got <= 0) break
                n += got
            }
            if (!running) break
            if (n < FRAME) {
                consecErrors++
                lastError = "麦克风读不到声音"
                if (consecErrors >= MAX_CONSEC_READ_ERRORS) {
                    Log.w(TAG, "麦克风连续 $consecErrors 次读取失败，主动释放避免死循环耗电")
                    synchronized(this) {
                        if (rec === r) {
                            running = false
                            rec = null
                            thread = null
                            try { r.stop() } catch (_: Exception) { }
                            try { r.release() } catch (_: Exception) { }
                        }
                    }
                    try { onError?.invoke(lastError) } catch (_: Exception) { }
                    break
                }
                try { Thread.sleep(200) } catch (_: InterruptedException) { break }
                continue
            }
            consecErrors = 0
            try { onFrame(buf.copyOf()) } catch (e: Exception) { Log.w(TAG, "麦克风这一帧没处理成", e) }
        }
    }
}
