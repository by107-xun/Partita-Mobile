package com.partita.phone

import android.content.Context
import android.util.Base64
import org.json.JSONObject

class Pairing(
    val id: String,
    val token: String,
    val key: ByteArray,
    val relay: String?,
    val pin: String?,
    val lan: List<String>,
) {
    companion object {
        private val ID_RE = Regex("^[A-Za-z0-9_-]{1,32}$")
        private const val PREFS = "pairing"

        fun parse(text: String): Pairing? = try {
            val j = JSONObject(text.trim())
            val key = Base64.decode(j.getString("key"), Base64.DEFAULT)
            val id = j.getString("id")
            val relay = j.optString("relay").takeIf { it.startsWith("wss://") }
            val pin = j.optString("pin").lowercase().takeIf { Regex("^[0-9a-f]{64}$").matches(it) }
            val lanArr = j.optJSONArray("lan")
            val lan = if (lanArr == null) emptyList() else (0 until lanArr.length()).map { lanArr.getString(it) }
            if (j.optInt("v") != 1 || key.size != 32 || !ID_RE.matches(id)) null
            else Pairing(id, j.getString("token"), key, relay, if (relay != null) pin else null, lan)
        } catch (e: Exception) {
            null
        }

        fun load(ctx: Context): Pairing? =
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("pair", null)?.let { parse(it) }

        fun save(ctx: Context, text: String): Pairing? {
            val p = parse(text) ?: return null
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("pair", text.trim()).apply()
            return p
        }

        fun clear(ctx: Context) {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply()
        }
    }
}
