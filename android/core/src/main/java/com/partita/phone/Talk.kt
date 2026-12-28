package com.partita.phone

import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.abs

class Talk(private val send: (JSONObject, ByteArray?) -> Boolean, private val onEnd: (String) -> Unit) {
    companion object {
        private const val TAG = "Partita"
        private const val IDLE_MS = 40_000L
        private const val WAKE_IDLE_MS = 10_000L
        private const val VOICE_PEAK = 2500
        private const val BARGE_X = 3.0
        private const val BARGE_FRAMES = 3
        private const val BARGE_MIN_RMS = 1200.0
        private const val BARGE_GRACE_MS = 600L
        private const val PROBE_FRAMES = 10
    }

    @Volatile var running = false; private set
    @Volatile var muteSpeaker = false
    @Volatile private var playing = false
    @Volatile private var lastActive = 0L
    @Volatile private var heardAny = false
    private var byWake = false
    private val main = Handler(Looper.getMainLooper())
    private val queue = ConcurrentLinkedQueue<ByteArray>()
    private var player: MediaPlayer? = null
    @Volatile private var playGen = 0
    @Volatile private var playStartAt = 0L
    private var echoFloor = 300.0
    private var bargeRun = 0
    private val recent = ArrayDeque<ShortArray>()
    @Volatile private var finishing: (() -> Unit)? = null
    @Volatile private var resetEcho = false
    private val probe = ArrayList<ShortArray>()
    @Volatile private var awaiting = false
    private var awaitSince = 0L
    @Volatile private var bargeOk: Boolean? = null
    private var cooldownUntil = 0L
    private var lastRms = 0.0

    fun start(preRoll: ShortArray?) {
        running = true
        byWake = preRoll != null
        lastActive = System.currentTimeMillis()
        if (preRoll != null) {
            var off = 0
            while (off < preRoll.size) {
                val n = minOf(MicHub.FRAME, preRoll.size - off)
                send(JSONObject().put("type", "talk_audio"), pcmBytes(preRoll, off, n))
                off += n
            }
        }
    }

    private fun pcmBytes(pcm: ShortArray, off: Int, n: Int, silent: Boolean = false): ByteArray {
        val b = ByteArray(n * 2)
        for (i in 0 until n) {
            val v = if (silent) 0 else pcm[off + i].toInt()
            b[i * 2] = (v and 0xff).toByte()
            b[i * 2 + 1] = ((v shr 8) and 0xff).toByte()
        }
        return b
    }

    fun onFrame(frame: ShortArray) {
        if (!running) return
        val now = System.currentTimeMillis()
        if (resetEcho) { resetEcho = false; echoFloor = 300.0; bargeRun = 0; recent.clear() }
        bargeOk?.let { ok ->
            bargeOk = null; awaiting = false
            if (ok) confirmBarge() else { DebugLog.i("说话：那一秒不是你（多半是它自己的声音），接着放"); probe.clear(); cooldownUntil = now + 1500; echoFloor = maxOf(echoFloor, lastRms) }
        }
        if (awaiting && now - awaitSince > 3000) { awaiting = false; probe.clear() }
        var e = 0.0
        for (v in frame) e += v.toDouble() * v
        val rms = Math.sqrt(e / frame.size)
        if (playing && finishing == null) {
            if (probe.isNotEmpty()) {
                if (probe.size < 30) probe.add(frame)
                if (!awaiting && probe.size >= PROBE_FRAMES) {
                    awaiting = true; awaitSince = now
                    send(JSONObject().put("type", "talk_barge"), joined(probe))
                }
            } else {
                recent.addLast(frame); while (recent.size > BARGE_FRAMES + 2) recent.removeFirst()
                if (now > cooldownUntil && now - playStartAt > BARGE_GRACE_MS && rms > maxOf(echoFloor * BARGE_X, BARGE_MIN_RMS)) {
                    if (++bargeRun >= BARGE_FRAMES) { bargeRun = 0; probe.addAll(recent); recent.clear() }
                } else {
                    bargeRun = 0
                    echoFloor = echoFloor * 0.9 + rms * 0.1
                }
            }
        }
        lastRms = rms
        send(JSONObject().put("type", "talk_audio"), pcmBytes(frame, 0, frame.size, silent = playing))
        if (!playing) {
            var peak = 0
            for (v in frame) { val a = abs(v.toInt()); if (a > peak) peak = a }
            if (peak >= VOICE_PEAK) lastActive = now
        }
        val idle = if (byWake && !heardAny) WAKE_IDLE_MS else IDLE_MS
        if (!playing && now - lastActive > idle) {
            running = false
            main.post { stop(); onEnd(if (byWake && !heardAny) "没听到后面的话（可能是误醒）" else "一阵子没说话，先结束了") }
        }
    }

    private fun joined(frames: List<ShortArray>): ByteArray {
        val n = frames.sumOf { it.size }
        val all = ShortArray(n)
        var o = 0
        for (f in frames) { System.arraycopy(f, 0, all, o, f.size); o += f.size }
        return pcmBytes(all, 0, n)
    }

    fun bargeResult(ok: Boolean) { bargeOk = ok }

    private fun confirmBarge() {
        playGen++
        queue.clear()
        playing = false
        main.post {
            try { player?.stop() } catch (_: Exception) { }
            try { player?.release() } catch (_: Exception) { }
            player = null
            playing = false
        }
        DebugLog.i("说话：他开口打断（电脑核过是他，回声地板 ${echoFloor.toInt()}）")
        for (f in probe) send(JSONObject().put("type", "talk_audio"), pcmBytes(f, 0, f.size))
        probe.clear()
        touch()
    }

    fun finishThenStop(after: () -> Unit) {
        if (!running) { after(); return }
        running = false
        if (player == null && queue.isEmpty()) { stop(); after(); return }
        finishing = after
    }

    fun heard() { heardAny = true; touch() }

    fun touch() { lastActive = System.currentTimeMillis() }

    fun play(audio: ByteArray) {
        if (!running && finishing == null) return
        touch()
        if (muteSpeaker) return
        queue.add(audio)
        main.post { if (player == null) next() }
    }

    private fun next() {
        val a = queue.poll()
        val fin = finishing
        if (a == null || (!running && fin == null)) {
            playing = false; player = null; touch()
            if (fin != null) { finishing = null; stop(); fin() }
            return
        }
        playing = true
        playStartAt = System.currentTimeMillis()
        resetEcho = true
        val gen = playGen
        val p = MediaPlayer()
        player = p
        try {
            p.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            p.setDataSource(object : MediaDataSource() {
                override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
                    if (position >= a.size) return -1
                    val n = minOf(size, (a.size - position).toInt())
                    System.arraycopy(a, position.toInt(), buffer, offset, n)
                    return n
                }
                override fun getSize(): Long = a.size.toLong()
                override fun close() {}
            })
            p.setOnCompletionListener {
                try { it.release() } catch (_: Exception) { }
                if (gen == playGen && player === it) { player = null; next() }
            }
            p.setOnErrorListener { mp, _, _ ->
                try { mp.release() } catch (_: Exception) { }
                if (gen == playGen && player === mp) { player = null; next() }
                true
            }
            p.prepare()
            p.start()
        } catch (e: Exception) {
            Log.w(TAG, "说话：放不出来", e)
            try { p.release() } catch (_: Exception) { }
            if (gen == playGen && player === p) { player = null; next() }
        }
    }

    fun stop() {
        running = false
        playGen++
        queue.clear()
        main.post { try { player?.stop() } catch (_: Exception) { }; try { player?.release() } catch (_: Exception) { }; player = null; playing = false }
    }
}
