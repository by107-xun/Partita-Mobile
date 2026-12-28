package com.partita.phone

object PrivateAudioPolicy {
    const val TYPE_BUILTIN_EARPIECE = 1
    const val TYPE_BUILTIN_SPEAKER = 2
    const val TYPE_WIRED_HEADSET = 3
    const val TYPE_WIRED_HEADPHONES = 4
    const val TYPE_BLUETOOTH_SCO = 7
    const val TYPE_BLUETOOTH_A2DP = 8
    const val TYPE_USB_HEADSET = 22
    const val TYPE_HEARING_AID = 23
    const val TYPE_BUILTIN_SPEAKER_SAFE = 24
    const val TYPE_BLE_HEADSET = 26
    const val TYPE_BLE_SPEAKER = 27

    private val MAC_RE = Regex("\\b(?:[0-9a-fA-F]{2}[:-]){5}[0-9a-fA-F]{2}\\b")
    private val PHONE_MODEL_CODE_RE = Regex(
        "^(?:V\\d{4}[A-Z0-9]?|PD\\d{4}[A-Z]?|SM-[A-Z]\\d{3}[A-Z0-9]{0,3}|2\\d{4}[A-Z0-9]{4,6}|M\\d{4}[A-Z0-9]{2,6}|P[A-Z]{2}\\d{3}|CPH\\d{4}|RMX\\d{4}|[A-Z]{3}-(?:AL|AN|TL|TN|BD|NX|LX)\\d{2}[A-Z]?)$",
        RegexOption.IGNORE_CASE,
    )
    private val WEARABLE_RE = Regex("\\b(?:watch|band|fit|ring|glasses)\\b|手表|手环|智能眼镜", RegexOption.IGNORE_CASE)
    private val CAR_RE = Regex("\\b(?:car|auto|carplay|carlife|hicar|mycar)\\b|车载|车机", RegexOption.IGNORE_CASE)
    private val SPEAKER_RE = Regex(
        "\\b(?:speaker|soundbar|soundlink|homepod|jbl|marshall)\\b|音箱|音响|喇叭|小爱音箱|小度|天猫精灵",
        RegexOption.IGNORE_CASE,
    )

    data class OutputInfo(
        val type: Int,
        val productName: String,
    )

    fun cleanName(raw: String): String =
        raw.replace(MAC_RE, "").replace(Regex("[\\r\\n\\t]+"), " ").replace(Regex("\\s+"), " ").trim().take(32)

    fun isWiredHeadsetType(type: Int): Boolean =
        type == TYPE_WIRED_HEADSET || type == TYPE_WIRED_HEADPHONES || type == TYPE_USB_HEADSET

    fun isWirelessMediaHeadsetType(type: Int): Boolean =
        type == TYPE_BLUETOOTH_A2DP || type == TYPE_BLE_HEADSET || type == TYPE_HEARING_AID

    fun isPhantomPhoneModel(rawName: String, phoneModel: String): Boolean {
        val clean = cleanName(rawName)
        if (clean.isEmpty()) return false
        val model = cleanName(phoneModel)
        if (model.isNotEmpty() && clean.equals(model, ignoreCase = true)) return true
        return !clean.contains(' ') && PHONE_MODEL_CODE_RE.matches(clean)
    }

    fun classifyWirelessMediaOutput(rawName: String, phoneModel: String): String? {
        val clean = cleanName(rawName)
        if (clean.isEmpty() || isPhantomPhoneModel(clean, phoneModel)) return null
        return when {
            WEARABLE_RE.containsMatchIn(clean) -> "wearable"
            CAR_RE.containsMatchIn(clean) -> "car"
            SPEAKER_RE.containsMatchIn(clean) -> "audio_speaker"
            else -> "audio_headset"
        }
    }

    fun isPrivateMediaOutput(type: Int, rawName: String, phoneModel: String): Boolean {
        if (isWiredHeadsetType(type)) return true
        if (!isWirelessMediaHeadsetType(type)) return false
        return classifyWirelessMediaOutput(rawName, phoneModel) == "audio_headset"
    }

    fun isRoutedExclusivelyToPrivateHeadset(routed: List<OutputInfo>, phoneModel: String): Boolean {
        if (routed.isEmpty()) return false
        return routed.all { isPrivateMediaOutput(it.type, it.productName, phoneModel) }
    }
}
