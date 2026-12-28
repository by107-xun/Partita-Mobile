package com.partita.phone

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.nio.FloatBuffer
import java.util.Collections

object OfflineSpeakerVerifier {
    private const val MODEL_FILENAME = "speaker.onnx"
    private const val OWNER_EMB_FILENAME = "owner_emb.json"
    private const val MIN_MODEL_BYTES = 10L * 1024L * 1024L

    @Volatile private var ortEnv: OrtEnvironment? = null
    @Volatile private var session: OrtSession? = null
    @Volatile private var ownerEmbCache: FloatArray? = null
    private val lock = Any()

    private fun modelDir(ctx: Context) = File(ctx.filesDir, "models").apply { mkdirs() }
    fun modelFile(ctx: Context) = File(modelDir(ctx), MODEL_FILENAME)
    fun ownerEmbFile(ctx: Context) = File(modelDir(ctx), OWNER_EMB_FILENAME)

    fun hasModel(ctx: Context): Boolean {
        val f = modelFile(ctx)
        return f.exists() && f.length() >= MIN_MODEL_BYTES
    }

    fun loadOwnerEmbedding(ctx: Context): FloatArray? {
        ownerEmbCache?.let { return it }
        val f = ownerEmbFile(ctx)
        if (!f.exists()) return null
        return try {
            val arr = JSONArray(f.readText())
            if (arr.length() <= 0) null
            else FloatArray(arr.length()) { i -> arr.optDouble(i, 0.0).toFloat() }.also {
                ownerEmbCache = OfflineSpeakerGate.l2Normalize(it)
            }
        } catch (e: Exception) {
            DebugLog.i("离线声纹：读取主人声纹失败 ${e.message}")
            null
        }
    }

    fun saveOwnerEmbedding(ctx: Context, vec: FloatArray) {
        val norm = OfflineSpeakerGate.l2Normalize(vec)
        val arr = JSONArray()
        for (v in norm) arr.put(v.toDouble())
        val target = ownerEmbFile(ctx)
        val tmp = File(target.parentFile, "$OWNER_EMB_FILENAME.tmp")
        tmp.writeText(arr.toString())
        if (!tmp.renameTo(target)) {
            target.writeText(arr.toString())
            tmp.delete()
        }
        ownerEmbCache = norm
    }

    fun closeSession() {
        synchronized(lock) {
            try { session?.close() } catch (_: Exception) { }
            session = null
        }
    }

    fun isReady(ctx: Context): Boolean = hasModel(ctx) && loadOwnerEmbedding(ctx) != null

    private fun ensureSession(ctx: Context): OrtSession? {
        session?.let { return it }
        if (!hasModel(ctx)) return null
        synchronized(lock) {
            session?.let { return it }
            return try {
                val env = ortEnv ?: OrtEnvironment.getEnvironment().also { ortEnv = it }
                OrtSession.SessionOptions().use { opts ->
                    opts.setIntraOpNumThreads(2)
                    opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    env.createSession(modelFile(ctx).absolutePath, opts).also {
                        session = it
                        DebugLog.i("离线声纹：已加载 ${modelFile(ctx).length() / 1024 / 1024}MB speaker.onnx")
                    }
                }
            } catch (e: Exception) {
                DebugLog.i("离线声纹：加载 speaker.onnx 失败 ${e.message}")
                null
            }
        }
    }

    fun computeEmbedding(ctx: Context, pcm: ShortArray): FloatArray? {
        val sess = ensureSession(ctx) ?: return null
        val env = ortEnv ?: return null
        val fbank = OfflineSpeakerGate.extractFbank80(pcm)
        if (fbank.frames < 12) return null
        return try {
            val shape = longArrayOf(1L, fbank.frames.toLong(), OfflineSpeakerGate.NUM_MELS.toLong())
            OnnxTensor.createTensor(env, FloatBuffer.wrap(fbank.data), shape).use { inputTensor ->
                val inputName = sess.inputNames.firstOrNull() ?: "x"
                sess.run(Collections.singletonMap(inputName, inputTensor)).use { results ->
                    val raw = results[0].value
                    val vec = when (raw) {
                        is Array<*> -> (raw.firstOrNull() as? FloatArray)
                        is FloatArray -> raw
                        else -> null
                    } ?: return null
                    OfflineSpeakerGate.l2Normalize(vec)
                }
            }
        } catch (e: Exception) {
            DebugLog.i("离线声纹：推理异常 ${e.message}")
            null
        }
    }

    fun enrollFromTakes(ctx: Context, takes: List<ShortArray>): Boolean {
        if (!hasModel(ctx) || takes.isEmpty()) return false
        val embs = takes.mapNotNull { computeEmbedding(ctx, it) }
        val avg = OfflineSpeakerGate.averageUnitEmbedding(embs) ?: return false
        saveOwnerEmbedding(ctx, avg)
        DebugLog.i("离线声纹：已基于 ${embs.size} 段唤醒样本更新端侧主人声纹（${avg.size} 维）")
        return true
    }

    fun verifyOwner(
        ctx: Context,
        pcm: ShortArray,
        threshold: Float = OfflineSpeakerGate.DEFAULT_OWNER_THRESHOLD,
    ): OfflineSpeakerGate.VerifyOutcome? {
        val owner = loadOwnerEmbedding(ctx) ?: return null
        val cand = computeEmbedding(ctx, pcm) ?: return null
        return OfflineSpeakerGate.verifyOwnerSimilarity(cand, owner, threshold)
    }

    private fun attachPairedAuthHeaders(ctx: Context, conn: HttpURLConnection, path: String) {
        val pair = Pairing.load(ctx) ?: return
        val ts = System.currentTimeMillis().toString()
        val mac = javax.crypto.Mac.getInstance("HmacSHA256").apply {
            init(javax.crypto.spec.SecretKeySpec(pair.key, "HmacSHA256"))
        }
        val sig = mac.doFinal("$path:$ts".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
        conn.setRequestProperty("X-Partita-Phone-Id", pair.id)
        conn.setRequestProperty("X-Partita-Phone-Ts", ts)
        conn.setRequestProperty("X-Partita-Phone-Sig", sig)
    }

    fun syncFromPc(ctx: Context, lanBaseUrl: String): Boolean {
        val base = lanBaseUrl.trimEnd('/')
        return try {
            if (!hasModel(ctx)) {
                val target = modelFile(ctx)
                val tmp = File(target.parentFile, "$MODEL_FILENAME.tmp")
                val modelPath = "/api/models/speaker.onnx"
                val conn = (URL("$base$modelPath").openConnection() as HttpURLConnection).apply {
                    connectTimeout = 8_000
                    readTimeout = 60_000
                    attachPairedAuthHeaders(ctx, this, modelPath)
                }
                try {
                    if (conn.responseCode != 200) return false
                    conn.inputStream.use { input ->
                        tmp.outputStream().use { output -> input.copyTo(output, 64 * 1024) }
                    }
                } finally {
                    conn.disconnect()
                }
                if (tmp.length() < MIN_MODEL_BYTES) {
                    tmp.delete()
                    return false
                }
                synchronized(lock) {
                    try { session?.close() } catch (_: Exception) { }
                    session = null
                    if (!tmp.renameTo(target)) {
                        tmp.copyTo(target, overwrite = true)
                        tmp.delete()
                    }
                }
            }
            val embPath = "/api/voiceprint/owner-embedding"
            val embConn = (URL("$base$embPath").openConnection() as HttpURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 10_000
                attachPairedAuthHeaders(ctx, this, embPath)
            }
            try {
                if (embConn.responseCode == 200) {
                    val body = embConn.inputStream.bufferedReader().readText()
                    val obj = org.json.JSONObject(body)
                    val arr = obj.optJSONArray("embedding")
                    if (arr != null && arr.length() > 0) {
                        val vec = FloatArray(arr.length()) { i -> arr.optDouble(i, 0.0).toFloat() }
                        saveOwnerEmbedding(ctx, vec)
                    }
                }
            } finally {
                embConn.disconnect()
            }
            if (loadOwnerEmbedding(ctx) == null) {
                enrollFromTakes(ctx, Wake.takes(ctx))
            }
            DebugLog.i("离线声纹：PC 局域网同步完成（ready=${isReady(ctx)}）")
            isReady(ctx)
        } catch (e: Exception) {
            DebugLog.i("离线声纹：同步失败 ${e.message}")
            false
        }
    }
}
