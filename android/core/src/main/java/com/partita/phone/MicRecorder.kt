package com.partita.phone

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import java.io.File
import java.nio.ByteOrder
import kotlin.math.abs

class MicRecorder(
    private val ctx: Context,
    private val outbox: Outbox,
    private val nightQuiet: (() -> Boolean)? = null,
    private val trimMaxBytes: Long = 1L shl 30,
    private val trimMaxAgeMs: Long = 7L * 24 * 3600_000L,
    private val onClip: () -> Unit,
) {
    companion object {
        private const val TAG = "Partita"
        const val MIN_SEG_MS = 25_000L
        const val MAX_SEG_MS = 45_000L
        private const val PAUSE_PEAK = 1500
        private const val PAUSE_MS = 1_000L
    }

    private val lock = Any()
    @Volatile var recording = false; private set
    @Volatile var lastError = ""; private set
    private var clip: AacClip? = null
    private var file: File? = null
    private var startAt = 0L
    private var peak = 0
    private var quietSince = 0L
    private val voiceGate = VoiceGate.forClips()
    private val nightGate = VoiceGate.forNightClips()
    private var breathPattern: NightBreathPattern? = null
    private fun isQuietNight() = try { nightQuiet?.invoke() == true } catch (_: Exception) { false }

    fun start() = synchronized(lock) { recording = true }

    fun stop(sendQuietLast: Boolean = true) = synchronized(lock) { recording = false; finish(last = true, sendQuietLast = sendQuietLast) }

    fun discard() = synchronized(lock) { recording = false; drop() }

    fun release() = stop()

    fun feed(frame: ShortArray) = synchronized(lock) {
        if (!recording) return@synchronized
        if (clip == null && !begin()) return@synchronized
        try { clip!!.write(frame) } catch (e: Exception) { Log.w(TAG, "随身听：写不进去", e); lastError = "编码出错"; drop(); return@synchronized }
        voiceGate.feed(frame)
        nightGate.feed(frame)
        breathPattern?.feed(frame)
        var p = 0
        for (v in frame) { val a = abs(v.toInt()); if (a > p) p = a }
        if (p > peak) peak = p
        val now = System.currentTimeMillis()
        if (p >= PAUSE_PEAK) quietSince = 0L else if (quietSince == 0L) quietSince = now
        val long = now - startAt
        if (long >= MAX_SEG_MS || (long >= MIN_SEG_MS && quietSince != 0L && now - quietSince >= PAUSE_MS)) finish(last = false)
    }

    private fun begin(): Boolean {
        val f = File(ctx.cacheDir, "mic-${System.currentTimeMillis()}.m4a")
        clip = try { AacClip(f) } catch (e: Exception) {
            Log.w(TAG, "随身听：编码器开不了", e); lastError = "编码器开不了"; f.delete(); return false
        }
        lastError = ""
        file = f; startAt = System.currentTimeMillis(); peak = 0; quietSince = 0L
        voiceGate.reset()
        nightGate.reset()
        breathPattern = if (isQuietNight()) NightBreathPattern() else null
        return true
    }

    private fun drop() { try { clip?.close() } catch (e: Exception) { }; clip = null; file?.delete(); file = null; voiceGate.reset(); nightGate.reset() }

    private fun finish(last: Boolean, sendQuietLast: Boolean = true) {
        val c = clip ?: return
        val f = file
        clip = null; file = null
        val ok = try { c.close() } catch (e: Exception) { false }
        if (f == null) return
        val end = System.currentTimeMillis()
        val night = isQuietNight()
        val repeated = !last && night && nightGate.hasSpeech && breathPattern?.looksRepetitive() == true
        val hasSpeech = if (night) nightGate.hasSpeech && !repeated else voiceGate.hasSpeech
        DebugLog.i(
            "随身听：一段 ${(end - startAt) / 1000} 秒，最响 $peak，" +
                "人声=${if (hasSpeech) "有" else "无"}(帧${voiceGate.voicedFrames}/轻声${voiceGate.sustainedFrames}/带通${voiceGate.maxBpRms}/周期${"%.2f".format(voiceGate.maxCorr)})" +
                (if (night) "（夜里门：${if (nightGate.hasSpeech) "过" else "不过"}，帧${nightGate.voicedFrames}）" else "") +
                (if (repeated) "（夜间重复呼吸节律，跳过）" else "") +
                if (last) "（最后一段）" else ""
        )
        if (!ok || (!hasSpeech && (!last || !sendQuietLast))) { f.delete(); return }
        val name = if (last) f.name.replace(".m4a", "-end.m4a") else f.name
        val err = f.inputStream().use { input -> outbox.addFile("audio", name, "audio/mp4", input, startAt, end) }
        f.delete()
        if (err != null) { Log.w(TAG, "随身听：一段没收进发件箱（$err）"); return }
        outbox.trim(maxBytes = trimMaxBytes, maxAgeMs = trimMaxAgeMs)
        onClip()
    }
}

class AacClip(file: File) {
    private val codec: MediaCodec
    private val muxer: MediaMuxer
    private val info = MediaCodec.BufferInfo()
    private var track = -1
    private var started = false
    private var samples = 0L

    init {
        var c: MediaCodec? = null
        var m: MediaMuxer? = null
        try {
            c = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            m = MediaMuxer(file.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, MicHub.RATE, 1)
            fmt.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            fmt.setInteger(MediaFormat.KEY_BIT_RATE, 32000)
            fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            c.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            c.start()
            codec = c
            muxer = m
        } catch (e: Exception) {
            try { c?.release() } catch (_: Exception) { }
            try { m?.release() } catch (_: Exception) { }
            throw e
        }
    }

    private fun pts() = samples * 1_000_000L / MicHub.RATE

    fun write(pcm: ShortArray) {
        var off = 0
        var stallTries = 0
        while (off < pcm.size) {
            val idx = codec.dequeueInputBuffer(10_000)
            if (idx < 0) {
                drain(false)
                if (++stallTries > 50) throw IllegalStateException("AAC encoder stalled")
                continue
            }
            stallTries = 0
            val ib = codec.getInputBuffer(idx)!!
            ib.clear()
            val n = minOf(ib.remaining() / 2, pcm.size - off)
            ib.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().put(pcm, off, n)
            codec.queueInputBuffer(idx, 0, n * 2, pts(), 0)
            samples += n
            off += n
            drain(false)
        }
    }

    private fun drain(eos: Boolean) {
        var idle = 0
        while (true) {
            val idx = codec.dequeueOutputBuffer(info, if (eos) 10_000 else 0)
            when {
                idx == MediaCodec.INFO_TRY_AGAIN_LATER -> { if (!eos || ++idle > 100) return }
                idx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> { track = muxer.addTrack(codec.outputFormat); muxer.start(); started = true }
                idx >= 0 -> {
                    val ob = codec.getOutputBuffer(idx)!!
                    if (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0) info.size = 0
                    if (info.size > 0 && started) {
                        ob.position(info.offset); ob.limit(info.offset + info.size)
                        muxer.writeSampleData(track, ob, info)
                    }
                    codec.releaseOutputBuffer(idx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                }
            }
        }
    }

    fun close(): Boolean {
        try {
            val idx = codec.dequeueInputBuffer(10_000)
            if (idx >= 0) codec.queueInputBuffer(idx, 0, 0, pts(), MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            drain(true)
        } catch (e: Exception) { }
        val ok = started
        try { if (started) muxer.stop() } catch (e: Exception) { }
        try { muxer.release() } catch (e: Exception) { }
        try { codec.stop() } catch (e: Exception) { }
        try { codec.release() } catch (e: Exception) { }
        return ok
    }
}
