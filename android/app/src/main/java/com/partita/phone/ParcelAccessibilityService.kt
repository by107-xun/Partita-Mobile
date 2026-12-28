package com.partita.phone

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import org.json.JSONObject

class ParcelAccessibilityService : AccessibilityService() {

    companion object {
        private const val PREFS = "parcel_screen_sync"
        private const val DEBOUNCE_MS = 900L
        private const val DEDUP_WINDOW_MS = 5 * 60_000L
        private const val MAX_DEPTH = 18
        private const val MAX_NODES = 320

        fun enabled(ctx: Context): Boolean =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean("on", true)

        fun setEnabled(ctx: Context, on: Boolean) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean("on", on).apply()
        }

        fun allowed(ctx: Context): Boolean {
            val enabledStr = Settings.Secure.getString(
                ctx.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            ) ?: return false
            val target = ComponentName(ctx, ParcelAccessibilityService::class.java)
            val flatFull = target.flattenToString()
            val flatShort = target.flattenToShortString()
            return enabledStr.split(':').any { entry ->
                entry.equals(flatFull, ignoreCase = true) || entry.equals(flatShort, ignoreCase = true)
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val sentFingerprints = HashMap<String, Long>()
    private lateinit var outbox: Outbox
    private var pendingRunnable: Runnable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        outbox = Outbox(this)
        DebugLog.init(this)
        DebugLog.i("快递页同步：已连上无障碍白名单服务")
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !enabled(this) || PhoneService.privacy) return
        val pkg = event.packageName?.toString()?.trim().orEmpty()
        if (!ParcelScreenFilter.isWhitelistedPackage(pkg)) return
        pendingRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable { captureActiveParcelScreen(pkg) }
        pendingRunnable = r
        mainHandler.postDelayed(r, DEBOUNCE_MS)
    }

    override fun onInterrupt() {
        pendingRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingRunnable = null
    }

    override fun onDestroy() {
        pendingRunnable?.let { mainHandler.removeCallbacks(it) }
        pendingRunnable = null
        super.onDestroy()
    }

    private fun captureActiveParcelScreen(expectedPkg: String) {
        if (!enabled(this) || PhoneService.privacy) return
        val root = try { rootInActiveWindow } catch (_: Exception) { null } ?: return
        try {
            val actualPkg = root.packageName?.toString()?.trim().orEmpty().ifEmpty { expectedPkg }
            if (!ParcelScreenFilter.isWhitelistedPackage(actualPkg)) return

            val lines = ArrayList<String>(64)
            var hasPassword = false
            var visited = 0

            fun walk(node: AccessibilityNodeInfo, depth: Int) {
                if (hasPassword || depth > MAX_DEPTH || visited >= MAX_NODES) return
                visited++
                if (node.isPassword) {
                    hasPassword = true
                    return
                }
                val cls = node.className?.toString().orEmpty()
                val isInput = node.isEditable || cls.endsWith("EditText")
                if (!isInput) {
                    val txt = node.text?.toString()?.trim().orEmpty()
                    val desc = node.contentDescription?.toString()?.trim().orEmpty()
                    if (txt.isNotEmpty() && txt.length <= 160) {
                        lines.add(txt)
                    } else if (desc.isNotEmpty() && desc.length <= 160) {
                        lines.add(desc)
                    }
                }
                val childCount = node.childCount
                for (i in 0 until childCount) {
                    if (hasPassword || visited >= MAX_NODES) break
                    val child = try { node.getChild(i) } catch (_: Exception) { null } ?: continue
                    try {
                        walk(child, depth + 1)
                    } finally {
                        try { child.recycle() } catch (_: Exception) {  }
                    }
                }
            }

            walk(root, 0)
            val clean = ParcelScreenFilter.extractCleanParcelText(actualPkg, lines, hasPassword) ?: return

            val now = System.currentTimeMillis()
            val fp = ParcelScreenFilter.fingerprint("$actualPkg|$clean")
            sentFingerprints.entries.removeAll { now - it.value > DEDUP_WINDOW_MS }
            if (sentFingerprints.put(fp, now) != null) return

            val app = try {
                packageManager.getApplicationLabel(packageManager.getApplicationInfo(actualPkg, 0)).toString()
            } catch (_: Exception) {
                actualPkg
            }
            if (!::outbox.isInitialized) outbox = Outbox(this)
            outbox.addEvent(
                JSONObject()
                    .put("type", "notification")
                    .put("pkg", actualPkg)
                    .put("app", app)
                    .put("title", "[PARCEL_SCREEN]")
                    .put("text", clean)
                    .put("at", now),
            )
            DebugLog.i("快递页同步：递了一屏（$app，${clean.lines().size}行）")
            PhoneService.pokeSender(this)
        } finally {
            try { root.recycle() } catch (_: Exception) {  }
        }
    }
}
