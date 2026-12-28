package com.partita.phone

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

class BluetoothReporter(
    private val ctx: Context,
    private val send: (JSONObject) -> Boolean,
) {
    companion object {
        private const val PREFS = "bluetooth_reporter"
        private const val HEARTBEAT_MS = 10 * 60_000L
        private val MAC_RE = Regex("\\b(?:[0-9a-fA-F]{2}[:-]){5}[0-9a-fA-F]{2}\\b")

        fun enabled(ctx: Context): Boolean =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", false)

        fun setEnabled(ctx: Context, on: Boolean) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
        }

        fun hasPermission(ctx: Context): Boolean =
            if (Build.VERSION.SDK_INT >= 31) {
                ctx.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
            } else {
                true
            }
    }

    private data class BtEntry(val kind: String, val label: String)
    private data class Snapshot(val devices: List<BtEntry>, val audioPrivate: Boolean, val wiredHeadset: Boolean)

    private val thread = HandlerThread("bt-reporter").apply { start() }
    private val handler = Handler(thread.looper)
    private val aclDevices = ConcurrentHashMap<String, BtEntry>()
    private val audioManager = ctx.getSystemService(AudioManager::class.java)
    private val btManager = ctx.getSystemService(BluetoothManager::class.java)
    private val mediaSpeechAttrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()
    private var running = false
    private var aclRegistered = false
    private var lastSig = ""
    private var lastSentAt = 0L

    private val audioCb = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = schedulePush(force = false)
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = schedulePush(force = false)
    }

    private val aclReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val action = intent?.action ?: return
            if (action == BluetoothAdapter.ACTION_STATE_CHANGED) {
                val st = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                if (st == BluetoothAdapter.STATE_OFF || st == BluetoothAdapter.STATE_TURNING_OFF) {
                    aclDevices.clear()
                    schedulePush(force = true)
                }
                return
            }
            val dev = if (Build.VERSION.SDK_INT >= 33) {
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
            } ?: return
            val key = try { dev.address } catch (_: SecurityException) { null } ?: return
            when (action) {
                BluetoothDevice.ACTION_ACL_CONNECTED -> {
                    aclDevices[key] = classifyBluetoothDevice(dev)
                    schedulePush(force = false)
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    aclDevices.remove(key)
                    schedulePush(force = false)
                }
            }
        }
    }

    private val heartbeat = object : Runnable {
        override fun run() {
            if (!running) return
            pushNow(force = true)
            handler.postDelayed(this, HEARTBEAT_MS)
        }
    }

    fun start() {
        if (!enabled(ctx)) {
            stop()
            return
        }
        if (running) {
            ensureAclMonitoring()
            schedulePush(force = true)
            return
        }
        running = true
        try {
            audioManager?.registerAudioDeviceCallback(audioCb, handler)
        } catch (e: Exception) {
            DebugLog.i("蓝牙：注册音频设备监听失败：${e.message}")
        }
        ensureAclMonitoring()
        DebugLog.i("蓝牙：状态汇报已开")
        handler.postDelayed(heartbeat, 3_000)
    }

    private fun ensureAclMonitoring() {
        if (aclRegistered || !hasPermission(ctx)) return
        try {
            val f = IntentFilter().apply {
                addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            }
            if (Build.VERSION.SDK_INT >= 33) {
                ctx.registerReceiver(aclReceiver, f, Context.RECEIVER_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                ctx.registerReceiver(aclReceiver, f)
            }
            aclRegistered = true
        } catch (e: Exception) {
            DebugLog.i("蓝牙：注册广播失败：${e.message}")
        }
        seedConnectedProfiles()
    }

    fun stop() {
        if (!running) return
        running = false
        handler.removeCallbacksAndMessages(null)
        try { audioManager?.unregisterAudioDeviceCallback(audioCb) } catch (_: Exception) { }
        if (aclRegistered) {
            try { ctx.unregisterReceiver(aclReceiver) } catch (_: Exception) { }
            aclRegistered = false
        }
        aclDevices.clear()
        lastSig = ""
    }

    fun release() {
        stop()
        thread.quitSafely()
    }

    fun resend() {
        if (running) schedulePush(force = true)
    }

    private fun schedulePush(force: Boolean) {
        handler.removeCallbacks(debouncedPush)
        if (force) lastSig = ""
        handler.postDelayed(debouncedPush, 800)
    }

    private val debouncedPush = Runnable { pushNow(force = false) }

    @SuppressLint("MissingPermission")
    private fun seedConnectedProfiles() {
        if (!hasPermission(ctx)) return
        val bm = btManager ?: return
        val adapter = bm.adapter ?: return
        try {
            for (d in bm.getConnectedDevices(BluetoothProfile.GATT)) {
                d.address?.let { aclDevices[it] = classifyBluetoothDevice(d) }
            }
        } catch (_: Exception) { }
        for (profile in listOf(BluetoothProfile.A2DP, BluetoothProfile.HEADSET)) {
            try {
                adapter.getProfileProxy(ctx, object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(p: Int, proxy: BluetoothProfile) {
                        try {
                            for (d in proxy.connectedDevices) {
                                d.address?.let { aclDevices[it] = classifyBluetoothDevice(d) }
                            }
                            schedulePush(force = false)
                        } catch (_: Exception) {
                        } finally {
                            try { adapter.closeProfileProxy(p, proxy) } catch (_: Exception) { }
                        }
                    }
                    override fun onServiceDisconnected(p: Int) {}
                }, profile)
            } catch (_: Exception) { }
        }
    }

    @SuppressLint("MissingPermission")
    private fun classifyBluetoothDevice(dev: BluetoothDevice): BtEntry {
        val rawName = try { if (hasPermission(ctx)) dev.name.orEmpty() else "" } catch (_: Exception) { "" }
        val cleanName = rawName.replace(MAC_RE, "").trim().take(32)
        val btClass = try { if (hasPermission(ctx)) dev.bluetoothClass else null } catch (_: Exception) { null }
        val major = btClass?.majorDeviceClass ?: -1
        val devClass = btClass?.deviceClass ?: -1
        val lower = cleanName.lowercase()

        val kind = when {
            major == BluetoothClass.Device.Major.WEARABLE ||
                lower.contains("watch") || lower.contains("band") || lower.contains("fit") ||
                cleanName.contains("手表") || cleanName.contains("手环") -> "wearable"
            devClass == BluetoothClass.Device.AUDIO_VIDEO_CAR_AUDIO ||
                lower.contains("car") || lower.contains("auto") ||
                cleanName.contains("车载") || cleanName.contains("车机") -> "car"
            devClass == BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET ||
                devClass == BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES ||
                devClass == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE ||
                lower.contains("pods") || lower.contains("buds") || lower.contains("tws") ||
                lower.contains("headset") || lower.contains("ear") ||
                cleanName.contains("耳机") -> "audio_headset"
            devClass == BluetoothClass.Device.AUDIO_VIDEO_LOUDSPEAKER ||
                devClass == BluetoothClass.Device.AUDIO_VIDEO_PORTABLE_AUDIO ||
                devClass == BluetoothClass.Device.AUDIO_VIDEO_HIFI_AUDIO ||
                lower.contains("speaker") || cleanName.contains("音箱") || cleanName.contains("音响") -> "audio_speaker"
            else -> "other"
        }
        return BtEntry(kind, cleanName.ifEmpty { defaultLabel(kind) })
    }

    private fun defaultLabel(kind: String): String = when (kind) {
        "audio_headset" -> "蓝牙耳机"
        "audio_speaker" -> "蓝牙音响"
        "car" -> "车载蓝牙"
        "wearable" -> "手表/手环"
        else -> "蓝牙外设"
    }

    private fun collectSnapshot(): Snapshot {
        val merged = LinkedHashMap<String, BtEntry>()
        val phoneModel = Build.MODEL.orEmpty().trim()
        var hasMediaHeadset = false
        var wiredHeadset = false

        try {
            val outs = audioManager?.getDevices(AudioManager.GET_DEVICES_OUTPUTS).orEmpty()
            for (d in outs) {
                val name = PrivateAudioPolicy.cleanName(d.productName?.toString().orEmpty())
                when (d.type) {
                    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP,
                    AudioDeviceInfo.TYPE_BLE_HEADSET,
                    AudioDeviceInfo.TYPE_HEARING_AID -> {
                        val kind = PrivateAudioPolicy.classifyWirelessMediaOutput(name, phoneModel) ?: continue
                        if (kind == "audio_headset") hasMediaHeadset = true
                        val label = name.ifEmpty { defaultLabel(kind) }
                        merged["$kind:${label.lowercase()}"] = BtEntry(kind, label)
                    }
                    AudioDeviceInfo.TYPE_BLE_SPEAKER -> {
                        val label = name.ifEmpty { "蓝牙音响" }
                        merged["audio_speaker:${label.lowercase()}"] = BtEntry("audio_speaker", label)
                    }
                    AudioDeviceInfo.TYPE_WIRED_HEADSET,
                    AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
                    AudioDeviceInfo.TYPE_USB_HEADSET -> {
                        wiredHeadset = true
                        hasMediaHeadset = true
                        merged["audio_headset:有线耳机"] = BtEntry("audio_headset", "有线耳机")
                    }
                }
            }
        } catch (_: Exception) { }

        val audioPrivate = try {
            val am = audioManager
            if (am == null) {
                false
            } else if (Build.VERSION.SDK_INT >= 33) {
                val routed = am.getAudioDevicesForAttributes(mediaSpeechAttrs).map {
                    PrivateAudioPolicy.OutputInfo(it.type, it.productName?.toString().orEmpty())
                }
                PrivateAudioPolicy.isRoutedExclusivelyToPrivateHeadset(routed, phoneModel)
            } else {
                @Suppress("DEPRECATION")
                hasMediaHeadset && !am.isSpeakerphoneOn && am.mode == AudioManager.MODE_NORMAL
            }
        } catch (_: Exception) {
            false
        }

        for (entry in aclDevices.values) {
            if (entry.kind == "audio_headset") continue
            merged["${entry.kind}:${entry.label.lowercase()}"] = entry
        }

        return Snapshot(merged.values.take(12), audioPrivate, wiredHeadset)
    }

    private fun pushNow(force: Boolean) {
        if (!running || !enabled(ctx) || PhoneService.privacy) return
        val snap = collectSnapshot()
        val list = snap.devices
        val audioPrivate = snap.audioPrivate
        val sig = "$audioPrivate|${snap.wiredHeadset}|" + list.joinToString(",") { "${it.kind}:${it.label}" }
        val now = System.currentTimeMillis()
        if (!force && sig == lastSig && now - lastSentAt < HEARTBEAT_MS) return

        val arr = JSONArray()
        for (item in list) {
            arr.put(JSONObject().put("kind", item.kind).put("label", item.label))
        }
        val msg = JSONObject()
            .put("type", "bluetooth")
            .put("connected", arr)
            .put("audioPrivate", audioPrivate)
            .put("audioRouteVerified", true)
            .put("wiredHeadset", snap.wiredHeadset)
            .put("phoneModel", Build.MODEL.orEmpty().trim())
            .put("at", now)
        if (send(msg)) {
            lastSig = sig
            lastSentAt = now
            DebugLog.i("蓝牙：已上报 ${list.size} 台（私密音频=${audioPrivate}，路由复核=true）")
        }
    }
}
