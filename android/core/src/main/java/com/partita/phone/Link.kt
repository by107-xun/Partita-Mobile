package com.partita.phone

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

class Link(
    private val ctx: Context,
    private val pair: Pairing,
    private val events: Events,
    private val deviceKind: String = "phone",
    private val appVersion: String = "0.5.0",
    private val alwaysTryLan: Boolean = false,
) {
    interface Events {
        fun onState(text: String)
        fun onWelcome(privacy: Boolean, cloudCore: Boolean = false, pcOnline: Boolean = true)
        fun onMessage(head: JSONObject, body: ByteArray)
        fun onTimedNotice(head: JSONObject)
    }

    enum class Via { LAN, RELAY }

    @Volatile var online = false; private set
    @Volatile var via: Via? = null; private set
    @Volatile private var ws: WebSocket? = null
    @Volatile private var sid: String? = null
    private val outSeq = AtomicLong(0)
    private var inSeq = 0L
    private var gen = 0
    private var backoff = 2000L
    @Volatile private var stopped = false
    @Volatile private var revokedOrDenied = false

    private val thread = HandlerThread("link").apply { start() }
    private val handler = Handler(thread.looper)

    private val base = OkHttpClient.Builder()
        .pingInterval(25, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .build()
    private val lanClient = base.newBuilder().connectTimeout(2, TimeUnit.SECONDS).build()
    private val relayClient: OkHttpClient? = pair.pin?.let { pin ->
        val tm = PinnedTrust(pin)
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(tm), null) }
        base.newBuilder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .sslSocketFactory(ssl.socketFactory, tm)
            .hostnameVerifier { _, _ -> true }
            .build()
    }

    private var tzReceiver: BroadcastReceiver? = null
    private var lastPcUp = false
    private var lastTzSentAt = 0L

    fun start() = handler.post {
        stopped = false
        registerTzReceiver()
        connect()
    }
    fun stop() = handler.post {
        stopped = true
        gen++
        handler.removeCallbacksAndMessages(null)
        unregisterTzReceiver()
        dropSocket()
        try { base.connectionPool.evictAll() } catch (_: Exception) { }
        try { base.dispatcher.executorService.shutdown() } catch (_: Exception) { }
        thread.quitSafely()
    }
    fun reconnect() = handler.post { if (!stopped && !revokedOrDenied) { backoff = 2000; dropSocket(); connect() } }

    fun sendTimezoneUpdate(): Boolean {
        val now = System.currentTimeMillis()
        val tz = TimeZone.getDefault()
        lastTzSentAt = now
        return send(
            JSONObject()
                .put("type", "tz_update")
                .put("tz", tz.id)
                .put("tzOffsetMin", tz.getOffset(now) / 60_000)
                .put("at", now)
        )
    }

    private fun registerTzReceiver() {
        if (tzReceiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                if (intent?.action == Intent.ACTION_TIMEZONE_CHANGED) {
                    handler.post { if (!stopped && online) sendTimezoneUpdate() }
                }
            }
        }
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(r, IntentFilter(Intent.ACTION_TIMEZONE_CHANGED), Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                ctx.registerReceiver(r, IntentFilter(Intent.ACTION_TIMEZONE_CHANGED))
            }
            tzReceiver = r
        } catch (_: Exception) { }
    }

    private fun unregisterTzReceiver() {
        val r = tzReceiver ?: return
        tzReceiver = null
        try { ctx.unregisterReceiver(r) } catch (_: Exception) { }
    }

    fun queued(): Long = ws?.queueSize() ?: 0

    @Synchronized
    fun send(head: JSONObject, body: ByteArray? = null): Boolean {
        val w = ws ?: return false
        val s = sid ?: return false
        if (!online) return false
        head.put("seq", outSeq.incrementAndGet()).put("sid", s)
        return w.send(Envelope.seal(pair.key, pair.id, 'u', head, body).toByteString())
    }

    fun onWifi(): Boolean {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return false
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun dropSocket() {
        online = false
        sid = null
        ws?.cancel()
        ws = null
    }

    private fun connect() {
        if (stopped) return
        val g = ++gen
        online = false; sid = null; inSeq = 0; outSeq.set(0)
        tryLan(g, if (alwaysTryLan || onWifi()) pair.lan else emptyList(), 0)
    }

    private fun tryLan(g: Int, hosts: List<String>, i: Int) {
        if (g != gen) return
        if (i >= hosts.size) { tryRelay(g); return }
        events.onState("在找家里的电脑…")
        val req = Request.Builder().url("ws://${hosts[i]}/phone").build()
        ws = lanClient.newWebSocket(req, Listener(g, Via.LAN) { tryLan(g, hosts, i + 1) })
    }

    private fun tryRelay(g: Int) {
        if (g != gen) return
        val client = relayClient
        if (pair.relay == null || client == null) {
            events.onState("连不上：没在家里 Wi-Fi 上，也没配服务器")
            later(g); return
        }
        events.onState("在连服务器…")
        val req = Request.Builder().url("${pair.relay}/phone").build()
        ws = client.newWebSocket(req, Listener(g, Via.RELAY) {
            events.onState("连不上服务器，等会儿再试")
            later(g)
        })
    }

    private fun later(g: Int) {
        val wait = backoff
        backoff = minOf(backoff * 2, 60_000)
        handler.postDelayed({ if (g == gen && !stopped) connect() }, wait)
    }

    private fun sendHello(w: WebSocket) {
        val caps = org.json.JSONArray()
        if (deviceKind == "watch") {
            caps.put("health").put("watch_sensors").put("watch_mic").put("live_answer").put("camera_ambient_note").put("watch_remote_snap").put("pc_state")
        } else {
            caps.put("calendar").put("calendar_write").put("bluetooth").put("health").put("chat_text").put("pc_state").put("camera_look").put("camera_request").put("camera_ambient")
        }
        val now = System.currentTimeMillis()
        val tz = TimeZone.getDefault()
        val head = JSONObject()
            .put("type", "hello").put("at", now)
            .put("app", appVersion).put("device", Build.MODEL).put("deviceKind", deviceKind)
            .put("calendar", deviceKind != "watch")
            .put("calendarWritable", deviceKind != "watch")
            .put("tz", tz.id)
            .put("tzOffsetMin", tz.getOffset(now) / 60_000)
            .put("caps", caps)
            .put("seq", outSeq.incrementAndGet())
        w.send(Envelope.seal(pair.key, pair.id, 'u', head).toByteString())
    }

    private inner class Listener(val g: Int, val v: Via, val failedBeforeOpen: () -> Unit) : WebSocketListener() {
        var opened = false

        override fun onOpen(webSocket: WebSocket, response: Response) {
            handler.post {
                if (g != gen) { webSocket.cancel(); return@post }
                opened = true
                via = v
                if (v == Via.LAN) {
                    webSocket.send(JSONObject().put("t", "hello").put("id", pair.id).toString())
                    sendHello(webSocket)
                } else {
                    webSocket.send(JSONObject().put("t", "hello").put("id", pair.id).put("token", pair.token).put("timed", true).toString())
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, text: String) {
            handler.post {
                if (g != gen) return@post
                val t = try { JSONObject(text).optString("t") } catch (e: Exception) { "" }
                when (t) {
                    "ok" -> sendHello(webSocket)
                    "brain_offline" -> {
                        online = false; sid = null; inSeq = 0; outSeq.set(0)
                        events.onState("电脑上的桌宠没开着（到点提醒照样收）")
                    }
                    "denied" -> {
                        revokedOrDenied = true
                        stopped = true
                        gen++
                        dropSocket()
                        events.onState("配对失效了，要重新扫码")
                    }
                    "revoked" -> {
                        revokedOrDenied = true
                        stopped = true
                        gen++
                        dropSocket()
                        events.onState("这台手机在电脑上被作废了，要重新扫码")
                    }
                }
            }
        }

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
            handler.post {
                if (g != gen) return@post
                val o = Envelope.open(pair.key, pair.id, 'd', bytes.toByteArray()) ?: return@post
                val h = o.first
                if (h.optString("type") == "timed_notice") { events.onTimedNotice(h); return@post }
                val seq = h.optLong("seq")
                if (seq <= inSeq) return@post
                inSeq = seq
                if (h.optString("type") == "welcome") {
                    sid = h.optString("sid")
                    online = true
                    backoff = 2000
                    val isCloud = h.optBoolean("cloudCore", false)
                    val pcUp = h.optBoolean("pcOnline", true)
                    events.onState(
                        if (isCloud) (if (pcUp) "已连云端 + 电脑" else "已连云端（电脑离线）")
                        else if (v == Via.LAN) "已连上 · 家里直连" else "已连上 · 经服务器"
                    )
                    lastPcUp = isCloud && pcUp
                    lastTzSentAt = System.currentTimeMillis()
                    events.onWelcome(h.optBoolean("privacy"), isCloud, pcUp)
                    return@post
                }
                if (h.optString("sid") != sid) return@post
                if (h.optString("type") == "pc_state") {
                    val up = h.optBoolean("online", false)
                    val now = System.currentTimeMillis()
                    if (up && (!lastPcUp || now - lastTzSentAt > 30 * 60_000L)) sendTimezoneUpdate()
                    lastPcUp = up
                }
                try {
                    events.onMessage(h, o.second)
                } catch (e: Exception) {
                    DebugLog.i("Link onMessage 处理异常(${h.optString("type")}): ${e.javaClass.simpleName}")
                }
            }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = ended()
        override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = ended()
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }

        private fun ended() {
            handler.post {
                if (g != gen || stopped || revokedOrDenied) return@post
                if (!opened) { failedBeforeOpen(); return@post }
                online = false; sid = null; ws = null
                events.onState("断了，等会儿重连")
                later(g)
            }
        }
    }

    private class PinnedTrust(private val pin: String) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = throw CertificateException()
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            val fp = MessageDigest.getInstance("SHA-256").digest(chain[0].encoded).joinToString("") { "%02x".format(it) }
            if (fp != pin) throw CertificateException("证书指纹对不上")
        }
        override fun getAcceptedIssuers(): Array<X509Certificate> = arrayOf()
    }
}
