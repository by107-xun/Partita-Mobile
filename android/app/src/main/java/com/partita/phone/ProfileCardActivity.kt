package com.partita.phone

import android.Manifest
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Typeface
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.ExifInterface
import android.media.MediaRecorder
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.google.zxing.BarcodeFormat
import com.journeyapps.barcodescanner.BarcodeEncoder
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.max

class ProfileCardActivity : ComponentActivity() {
    companion object {
        private val VOICE_PROMPTS = listOf(
            "东南西北，春夏秋冬，甲乙丙丁，一二三四五六。",
            "零一二三四，五六七八九，九八七六五，四三二一零。",
            "三七零五，八二九六，四一零八，九五二七。",
        )
    }

    private var activeMode = "edit"
    private var pickingMediaKind = "avatar"
    private var lastScannedRaw = ""
    private var lastShareUrl = ""
    private var voicePromptIdx = 0
    @Volatile private var recordingVoice = false
    private var lastHandledImportResult: JSONObject? = null
    private var activeDialog: AlertDialog? = null

    private lateinit var rootScroll: ScrollView
    private lateinit var topTitleTv: TextView
    private lateinit var statusLine: TextView
    private lateinit var tabEditBtn: LinearLayout
    private lateinit var tabEditLabel: TextView
    private lateinit var tabEditIcon: ImageView
    private lateinit var tabQrBtn: LinearLayout
    private lateinit var tabQrLabel: TextView
    private lateinit var tabQrIcon: ImageView
    private lateinit var tabScanBtn: LinearLayout
    private lateinit var tabScanLabel: TextView
    private lateinit var tabScanIcon: ImageView

    private lateinit var editPane: LinearLayout
    private lateinit var qrPane: LinearLayout
    private lateinit var scanPane: LinearLayout

    private lateinit var avatarPreview: ImageView
    private lateinit var facePreview: ImageView
    private lateinit var voiceStatusBadge: TextView
    private lateinit var voicePromptText: TextView
    private lateinit var recordVoiceBtn: LinearLayout
    private lateinit var recordVoiceLabel: TextView
    private lateinit var inNickname: EditText
    private lateinit var inCalling: EditText
    private lateinit var inBio: EditText
    private lateinit var inLikes: EditText
    private lateinit var inDislikes: EditText
    private lateinit var inCity: EditText
    private lateinit var inRole: EditText
    private lateinit var inMbti: EditText
    private lateinit var inBirthday: EditText
    private lateinit var inNote: EditText
    private lateinit var cbInfo: CheckBox
    private lateinit var cbAvatar: CheckBox
    private lateinit var cbFace: CheckBox
    private lateinit var cbVoice: CheckBox

    private lateinit var qrAvatarImg: ImageView
    private lateinit var qrNameTv: TextView
    private lateinit var qrSubTv: TextView
    private lateinit var qrImage: ImageView
    private lateinit var qrPlaceholder: TextView
    private lateinit var qrMeta: TextView
    private lateinit var qrModulesRow: LinearLayout

    private lateinit var scanInput: EditText
    private lateinit var previewBox: LinearLayout
    private lateinit var previewMsg: TextView
    private lateinit var previewDetail: TextView
    private lateinit var previewAvatarImg: ImageView
    private lateinit var previewFaceImg: ImageView
    private lateinit var importActionsBox: LinearLayout
    private lateinit var resultMsg: TextView

    private val pickImage = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        val kind = pickingMediaKind
        Toast.makeText(this, "正在处理图片…", Toast.LENGTH_SHORT).show()
        Thread({
            val b64 = encodeResizedJpegBase64(uri, 512)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (b64 == null) {
                    Toast.makeText(this, "图片读取失败，换一张试试", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                if (PhoneService.setMyProfileCardMedia(kind, base64 = b64, clear = false)) {
                    Toast.makeText(this, if (kind == "avatar") "正在同步头像…" else "正在核验并同步自拍…", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "暂未连上电脑大脑", Toast.LENGTH_SHORT).show()
                }
            }
        }, "profile-card-img").start()
    }

    private val qrScanner = registerForActivityResult(ScanContract()) { res ->
        val raw = res.contents?.trim().orEmpty()
        if (raw.isEmpty()) return@registerForActivityResult
        lastScannedRaw = raw
        scanInput.setText(raw)
        runPreview(raw)
    }

    private val reqMicPerm = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startRecordVoiceprint()
        else Toast.makeText(this, "需要麦克风权限才能录制声纹", Toast.LENGTH_SHORT).show()
    }

    private fun dp(v: Float): Int = (v * resources.displayMetrics.density).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val rawMode = intent.getStringExtra("mode") ?: "edit"
        activeMode = when (rawMode) {
            "qr" -> "qr"
            "scan" -> "scan"
            else -> "edit"
        }
        buildUi()
        PhoneService.onProfileCardChanged = {
            runOnUiThread {
                if (!isFinishing && !isDestroyed) refreshFromService()
            }
        }
        PhoneService.requestMyProfileCard()
        if (activeMode == "qr") {
            PhoneService.publishMyProfileCard()
        }
        refreshFromService()
        if (activeMode == "scan") {
            launchQrScan()
        }
    }

    override fun onPause() {
        recordingVoice = false
        super.onPause()
    }

    override fun onDestroy() {
        recordingVoice = false
        try { activeDialog?.dismiss() } catch (_: Exception) {}
        activeDialog = null
        PhoneService.onProfileCardChanged = null
        super.onDestroy()
    }

    private fun buildUi() {
        val p = PhoneTheme.palette(this)
        val d = resources.displayMetrics.density
        @Suppress("DEPRECATION")
        window.statusBarColor = p.canvas
        @Suppress("DEPRECATION")
        window.navigationBarColor = p.canvas
        val insetsCtrl = WindowCompat.getInsetsController(window, window.decorView)
        insetsCtrl.isAppearanceLightStatusBars = !p.isDark
        insetsCtrl.isAppearanceLightNavigationBars = !p.isDark

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(p.canvas)
            fitsSystemWindows = true
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12f), dp(12f), dp(14f), dp(8f))
        }
        val backBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8f), dp(7f), dp(10f), dp(7f))
            background = PhoneTheme.rippleRoundBg(p.elevated, p.accentSoft, p.border, 10f, d)
            addView(ImageView(this@ProfileCardActivity).apply {
                setImageDrawable(UiIcons.drawable(UiIcons.Kind.ARROW_LEFT, p.textPrimary, dp(16f), strokeDp = 1.85f, density = d))
            }, LinearLayout.LayoutParams(dp(16f), dp(16f)).apply { marginEnd = dp(4f) })
            addView(TextView(this@ProfileCardActivity).apply {
                text = "返回"
                textSize = 13f
                setTextColor(p.textPrimary)
            })
            setOnClickListener { finish() }
        }
        topBar.addView(backBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(10f) })
        topTitleTv = TextView(this).apply {
            text = "个人资料卡"
            textSize = 16.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
        }
        topBar.addView(topTitleTv, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        root.addView(topBar)

        val segOuter = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4f), dp(4f), dp(4f), dp(4f))
            background = PhoneTheme.roundBg(p.elevated, p.border, 13f, d)
        }
        fun makeSegTab(label: String, icon: UiIcons.Kind, mode: String): Triple<LinearLayout, ImageView, TextView> {
            val ic = ImageView(this)
            val tv = TextView(this).apply {
                text = label
                textSize = 12.5f
            }
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                setPadding(dp(8f), dp(8f), dp(8f), dp(8f))
                addView(ic, LinearLayout.LayoutParams(dp(14f), dp(14f)).apply { marginEnd = dp(5f) })
                addView(tv)
                setOnClickListener { switchMode(mode) }
            }
            return Triple(box, ic, tv)
        }
        val (eBox, eIc, eTv) = makeSegTab("填写资料", UiIcons.Kind.EDIT, "edit")
        val (qBox, qIc, qTv) = makeSegTab("我的二维码", UiIcons.Kind.QR_CODE, "qr")
        val (sBox, sIc, sTv) = makeSegTab("扫好友", UiIcons.Kind.SCAN, "scan")
        tabEditBtn = eBox; tabEditIcon = eIc; tabEditLabel = eTv
        tabQrBtn = qBox; tabQrIcon = qIc; tabQrLabel = qTv
        tabScanBtn = sBox; tabScanIcon = sIc; tabScanLabel = sTv
        segOuter.addView(tabEditBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        segOuter.addView(tabQrBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        segOuter.addView(tabScanBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        val segWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), 0, dp(14f), dp(8f))
            addView(segOuter, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        root.addView(segWrap)

        statusLine = TextView(this).apply {
            textSize = 12f
            setTextColor(p.accent)
            setPadding(dp(12f), dp(8f), dp(12f), dp(8f))
            background = PhoneTheme.roundBg(p.accentSoft, 0, 10f, d)
            visibility = View.GONE
        }
        val statusWrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), 0, dp(14f), dp(6f))
            addView(statusLine, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        root.addView(statusWrap)

        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(4f), dp(14f), dp(28f))
        }

        editPane = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val mediaCard = cardContainer(p, d)
        mediaCard.addView(sectionHeader("头像、自拍与声纹", UiIcons.Kind.CAMERA, p, d))
        val imgRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(10f), 0, dp(4f))
        }
        avatarPreview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = PhoneTheme.roundBg(p.elevated, p.border, 14f, d)
            clipToOutline = true
        }
        facePreview = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = PhoneTheme.roundBg(p.elevated, p.border, 14f, d)
            clipToOutline = true
        }
        imgRow.addView(buildPhotoCol("展示头像", "不限内容", avatarPreview, "avatar", UiIcons.Kind.IMAGE, p, d), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(10f) })
        imgRow.addView(buildPhotoCol("上传自拍", "自动验单人正脸", facePreview, "face", UiIcons.Kind.CAMERA, p, d), LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        mediaCard.addView(imgRow)

        val vpHeadRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(12f), 0, dp(6f))
        }
        vpHeadRow.addView(ImageView(this).apply {
            setImageDrawable(UiIcons.drawable(UiIcons.Kind.MIC, p.accent, dp(15f), strokeDp = 1.85f, density = d))
        }, LinearLayout.LayoutParams(dp(15f), dp(15f)).apply { marginEnd = dp(6f) })
        vpHeadRow.addView(TextView(this).apply {
            text = "声纹特征"
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        voiceStatusBadge = TextView(this).apply {
            text = "读取中…"
            textSize = 11.5f
            setTextColor(p.textSecondary)
            setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
            background = PhoneTheme.roundBg(p.elevated, p.border, 99f, d)
        }
        vpHeadRow.addView(voiceStatusBadge)
        mediaCard.addView(vpHeadRow)

        val promptBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(11f), dp(9f), dp(11f), dp(9f))
            background = PhoneTheme.roundBg(p.elevated, p.border, 11f, d)
        }
        promptBox.addView(TextView(this).apply {
            text = "推荐朗读（无意义音节数字，覆盖全音素声调，公开场合不尴尬）："
            textSize = 11.5f
            setTextColor(p.textMuted)
        })
        voicePromptText = TextView(this).apply {
            text = "「${VOICE_PROMPTS[0]}」"
            textSize = 14f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
            setPadding(0, dp(4f), 0, 0)
        }
        promptBox.addView(voicePromptText)
        mediaCard.addView(promptBox)

        val vpBtnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val (recBtn, recTv) = iconActionBtn("照着念录声纹（5秒）", UiIcons.Kind.MIC, primary = true, p = p, d = d) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                startRecordVoiceprint()
            } else {
                reqMicPerm.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        recordVoiceBtn = recBtn
        recordVoiceLabel = recTv
        vpBtnRow.addView(recordVoiceBtn, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) })
        vpBtnRow.addView(
            iconActionBtn("换一句", UiIcons.Kind.REFRESH, primary = false, p = p, d = d) {
                voicePromptIdx = (voicePromptIdx + 1) % VOICE_PROMPTS.size
                voicePromptText.text = "「${VOICE_PROMPTS[voicePromptIdx]}」"
            }.first,
            LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
        )
        mediaCard.addView(vpBtnRow, lpTop(8f))
        mediaCard.addView(TextView(this).apply {
            text = "仅导出声纹特征，不含原始录音，处理后立即删除。"
            textSize = 11.5f
            setTextColor(p.textMuted)
            setPadding(0, dp(6f), 0, 0)
        })
        editPane.addView(mediaCard, lpBottom(12f))

        val formCard = cardContainer(p, d)
        formCard.addView(sectionHeader("个人资料与喜好（全部选填）", UiIcons.Kind.EDIT, p, d))
        inNickname = fieldInput("昵称 / 名字（如：小橙）", p, d)
        inCalling = fieldInput("希望对方或桌宠怎么称呼我（选填）", p, d)
        inBio = fieldInput("一句话简介 / 签名（选填）", p, d, multiLine = true)
        inLikes = fieldInput("喜好 / 常聊话题（顿号或逗号分隔）", p, d)
        inDislikes = fieldInput("不太聊 / 避雷点（选填）", p, d)
        inCity = fieldInput("城市（选填）", p, d)
        inRole = fieldInput("专业 / 职业（选填）", p, d)
        inMbti = fieldInput("MBTI（选填）", p, d)
        inBirthday = fieldInput("生日（如 08-12，选填）", p, d)
        inNote = fieldInput("其他想让对方桌宠了解的说明（选填）", p, d)
        for (ed in listOf(inNickname, inCalling, inBio, inLikes, inDislikes, inCity, inRole, inMbti, inBirthday, inNote)) {
            formCard.addView(ed, lpTop(8f))
        }

        formCard.addView(labelTv("展示二维码时包含的模块", p, bold = true), lpTop(14f))
        cbInfo = makeCheckbox("基本资料 / 简介 / 喜好", p)
        cbAvatar = makeCheckbox("展示头像", p)
        cbFace = makeCheckbox("上传的自拍", p)
        cbVoice = makeCheckbox("声纹特征（不含录音）", p)
        for (cb in listOf(cbInfo, cbAvatar, cbFace, cbVoice)) formCard.addView(cb)

        val btnRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        btnRow.addView(
            iconActionBtn("保存资料卡", UiIcons.Kind.CHECK, primary = true, p = p, d = d) {
                saveForm(openQrAfter = false)
            }.first,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) },
        )
        btnRow.addView(
            iconActionBtn("展示二维码", UiIcons.Kind.QR_CODE, primary = false, p = p, d = d) {
                saveForm(openQrAfter = true)
            }.first,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        formCard.addView(btnRow, lpTop(12f))
        editPane.addView(formCard, lpBottom(12f))

        qrPane = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val qrCard = cardContainer(p, d).apply { gravity = Gravity.CENTER_HORIZONTAL }

        val qrProfileRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        qrAvatarImg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = PhoneTheme.roundBg(p.elevated, p.border, 13f, d)
            clipToOutline = true
        }
        qrProfileRow.addView(qrAvatarImg, LinearLayout.LayoutParams(dp(48f), dp(48f)).apply { marginEnd = dp(12f) })
        val qrWhoCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        qrNameTv = TextView(this).apply {
            text = "我的 Partita 资料卡"
            textSize = 15.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
        }
        qrSubTv = TextView(this).apply {
            text = "扫一扫录入头像、自拍、声纹与喜好"
            textSize = 12f
            setTextColor(p.textSecondary)
        }
        qrWhoCol.addView(qrNameTv)
        qrWhoCol.addView(qrSubTv, lpTop(2f))
        qrProfileRow.addView(qrWhoCol, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        qrCard.addView(qrProfileRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(14f) })

        val qrFrame = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
            background = PhoneTheme.roundBg(0xFFFFFFFF.toInt(), p.border, 16f, d)
        }
        qrImage = ImageView(this).apply { visibility = View.GONE }
        qrPlaceholder = TextView(this).apply {
            text = "正在生成二维码…"
            textSize = 13f
            gravity = Gravity.CENTER
            setTextColor(0xFF6B7280.toInt())
        }
        qrFrame.addView(qrImage, LinearLayout.LayoutParams(dp(230f), dp(230f)))
        qrFrame.addView(qrPlaceholder, LinearLayout.LayoutParams(dp(230f), dp(230f)))
        qrCard.addView(qrFrame, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { bottomMargin = dp(12f) })

        qrModulesRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        qrCard.addView(qrModulesRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8f) })

        qrMeta = TextView(this).apply {
            textSize = 12f
            gravity = Gravity.CENTER
            setTextColor(p.textSecondary)
            text = "二维码 15 分钟内有效，好友用 Partita 竖屏扫码即可导入"
        }
        qrCard.addView(qrMeta, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(12f) })

        val qrActionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        qrActionRow.addView(
            iconActionBtn("刷新二维码", UiIcons.Kind.REFRESH, primary = false, p = p, d = d) {
                if (!PhoneService.publishMyProfileCard()) {
                    Toast.makeText(this, "暂未连上电脑大脑", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "正在刷新二维码…", Toast.LENGTH_SHORT).show()
                }
            }.first,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginEnd = dp(8f) },
        )
        qrActionRow.addView(
            iconActionBtn("复制链接", UiIcons.Kind.LINK, primary = false, p = p, d = d) {
                if (lastShareUrl.isBlank()) {
                    Toast.makeText(this, "二维码还在生成中", Toast.LENGTH_SHORT).show()
                } else {
                    val cm = getSystemService(ClipboardManager::class.java)
                    cm?.setPrimaryClip(ClipData.newPlainText("Partita 资料卡", lastShareUrl))
                    Toast.makeText(this, "已复制资料卡链接", Toast.LENGTH_SHORT).show()
                }
            }.first,
            LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
        )
        qrCard.addView(qrActionRow, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(8f) })
        qrCard.addView(
            iconActionBtn("去修改资料卡", UiIcons.Kind.EDIT, primary = true, p = p, d = d) {
                switchMode("edit")
            }.first,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT),
        )
        qrPane.addView(qrCard, lpBottom(12f))

        scanPane = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scanCard = cardContainer(p, d)
        scanCard.addView(sectionHeader("扫描好友的 Partita 资料卡", UiIcons.Kind.SCAN, p, d))
        scanCard.addView(
            iconActionBtn("打开相机竖屏扫一扫", UiIcons.Kind.SCAN, primary = true, p = p, d = d) {
                launchQrScan()
            }.first,
            lpTop(10f),
        )
        scanInput = fieldInput("或粘贴资料卡链接 / 口令", p, d)
        scanCard.addView(scanInput, lpTop(10f))
        scanCard.addView(
            iconActionBtn("读取并预览资料卡", UiIcons.Kind.LINK, primary = false, p = p, d = d) {
                val raw = scanInput.text?.toString()?.trim().orEmpty()
                if (raw.isEmpty()) Toast.makeText(this, "请先扫码或粘贴链接", Toast.LENGTH_SHORT).show()
                else {
                    lastScannedRaw = raw
                    runPreview(raw)
                }
            }.first,
            lpTop(8f),
        )
        scanPane.addView(scanCard, lpBottom(12f))

        previewBox = cardContainer(p, d).apply { visibility = View.GONE }
        previewMsg = TextView(this).apply {
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
        }
        previewBox.addView(previewMsg)
        val pImgRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        previewAvatarImg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = PhoneTheme.roundBg(p.elevated, p.border, 12f, d)
            clipToOutline = true
            visibility = View.GONE
        }
        previewFaceImg = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            background = PhoneTheme.roundBg(p.elevated, p.border, 12f, d)
            clipToOutline = true
            visibility = View.GONE
        }
        pImgRow.addView(previewAvatarImg, LinearLayout.LayoutParams(dp(72f), dp(72f)).apply { marginEnd = dp(10f); topMargin = dp(8f) })
        pImgRow.addView(previewFaceImg, LinearLayout.LayoutParams(dp(72f), dp(72f)).apply { topMargin = dp(8f) })
        previewBox.addView(pImgRow)
        previewDetail = TextView(this).apply {
            textSize = 13f
            setTextColor(p.textSecondary)
            setPadding(0, dp(8f), 0, dp(8f))
        }
        previewBox.addView(previewDetail)
        importActionsBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        previewBox.addView(importActionsBox)
        scanPane.addView(previewBox, lpBottom(12f))

        resultMsg = TextView(this).apply {
            textSize = 13.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            background = PhoneTheme.roundBg(p.elevated, p.border, 14f, d)
            visibility = View.GONE
        }
        scanPane.addView(resultMsg, lpBottom(12f))

        body.addView(editPane)
        body.addView(qrPane)
        body.addView(scanPane)
        rootScroll = ScrollView(this).apply { addView(body) }
        root.addView(rootScroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        setContentView(root)
        switchMode(activeMode)
    }

    private fun switchMode(mode: String) {
        activeMode = mode
        val p = PhoneTheme.palette(this)
        val d = resources.displayMetrics.density
        editPane.visibility = if (mode == "edit") View.VISIBLE else View.GONE
        qrPane.visibility = if (mode == "qr") View.VISIBLE else View.GONE
        scanPane.visibility = if (mode == "scan") View.VISIBLE else View.GONE
        topTitleTv.text = when (mode) {
            "qr" -> "我的资料卡二维码"
            "scan" -> "扫好友资料卡"
            else -> "填写个人资料卡"
        }

        fun styleSeg(box: LinearLayout, ic: ImageView, tv: TextView, kind: UiIcons.Kind, active: Boolean) {
            val ink = if (active) p.ctaInk else p.textSecondary
            box.background = if (active) PhoneTheme.roundBg(p.ctaBg, 0, 10f, d) else null
            tv.setTextColor(ink)
            tv.setTypeface(null, if (active) Typeface.BOLD else Typeface.NORMAL)
            ic.setImageDrawable(UiIcons.drawable(kind, ink, dp(14f), strokeDp = 1.85f, density = d))
        }
        styleSeg(tabEditBtn, tabEditIcon, tabEditLabel, UiIcons.Kind.EDIT, mode == "edit")
        styleSeg(tabQrBtn, tabQrIcon, tabQrLabel, UiIcons.Kind.QR_CODE, mode == "qr")
        styleSeg(tabScanBtn, tabScanIcon, tabScanLabel, UiIcons.Kind.SCAN, mode == "scan")

        if (mode == "qr") {
            PhoneService.publishMyProfileCard()
        }
    }

    private fun startRecordVoiceprint() {
        if (recordingVoice) return
        recordingVoice = true
        recordVoiceBtn.isEnabled = false
        recordVoiceLabel.text = "录音中… 请自然读出示范句"
        Thread {
            val sr = 16000
            val durSec = 5
            val targetSamples = sr * durSec
            val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT).coerceAtLeast(4096)
            val rec = try {
                AudioRecord(MediaRecorder.AudioSource.MIC, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, minBuf * 2)
            } catch (_: Exception) {
                null
            }
            if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
                try { rec?.release() } catch (_: Exception) {}
                runOnUiThread {
                    recordingVoice = false
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    recordVoiceBtn.isEnabled = true
                    recordVoiceLabel.text = "照着念录声纹（5秒）"
                    Toast.makeText(this, "麦克风初始化失败，请稍后重试", Toast.LENGTH_SHORT).show()
                }
                return@Thread
            }
            val pcmBytes = ByteArray(targetSamples * 2)
            var offset = 0
            try {
                rec.startRecording()
                val tmp = ByteArray(3200)
                while (offset < pcmBytes.size && recordingVoice) {
                    val want = minOf(tmp.size, pcmBytes.size - offset)
                    val got = rec.read(tmp, 0, want)
                    if (got > 0) {
                        System.arraycopy(tmp, 0, pcmBytes, offset, got)
                        offset += got
                        val left = ((pcmBytes.size - offset) / (sr * 2.0)).coerceAtLeast(0.0)
                        runOnUiThread {
                            if (!isFinishing && !isDestroyed) {
                                recordVoiceLabel.text = "录音中… 剩余 ${"%.0f".format(kotlin.math.ceil(left))}s"
                            }
                        }
                    } else break
                }
            } catch (_: Exception) {
            } finally {
                try { rec.stop() } catch (_: Exception) {}
                try { rec.release() } catch (_: Exception) {}
            }
            val b64 = if (offset >= sr * 2) Base64.encodeToString(pcmBytes, 0, offset, Base64.NO_WRAP) else ""
            pcmBytes.fill(0)
            runOnUiThread {
                recordingVoice = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                recordVoiceBtn.isEnabled = true
                recordVoiceLabel.text = "照着念录声纹（5秒）"
                if (b64.isEmpty()) {
                    Toast.makeText(this, "录音过短，请靠近麦克风清晰读完示范句", Toast.LENGTH_SHORT).show()
                } else if (PhoneService.setMyProfileCardMedia("voiceprint", base64 = b64, clear = false)) {
                    Toast.makeText(this, "正在提取声纹特征…", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "暂未连上电脑大脑", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun launchQrScan() {
        val opts = ScanOptions().apply {
            setCaptureActivity(PortraitCaptureActivity::class.java)
            setDesiredBarcodeFormats(ScanOptions.QR_CODE)
            setPrompt("竖屏对准对方的 Partita 个人资料卡二维码")
            setBeepEnabled(false)
            setOrientationLocked(true)
        }
        qrScanner.launch(opts)
    }

    private fun runPreview(raw: String) {
        resultMsg.visibility = View.GONE
        previewBox.visibility = View.VISIBLE
        previewMsg.text = "正在读取对方资料卡…"
        previewDetail.text = ""
        importActionsBox.removeAllViews()
        previewAvatarImg.visibility = View.GONE
        previewFaceImg.visibility = View.GONE
        if (!PhoneService.previewProfileCard(raw)) {
            previewMsg.text = "暂未连上电脑大脑，请确认手机已联机后再扫"
        }
    }

    private fun saveForm(openQrAfter: Boolean) {
        fun splitCsv(s: String): JSONArray {
            val arr = JSONArray()
            s.split(Regex("[，,、/\\n]+")).map { it.trim() }.filter { it.isNotEmpty() }.forEach { arr.put(it) }
            return arr
        }
        val bi = JSONObject().apply {
            if (inCity.text.toString().isNotBlank()) put("city", inCity.text.toString().trim())
            if (inRole.text.toString().isNotBlank()) put("role", inRole.text.toString().trim())
            if (inMbti.text.toString().isNotBlank()) put("mbti", inMbti.text.toString().trim().uppercase())
            if (inBirthday.text.toString().isNotBlank()) put("birthday", inBirthday.text.toString().trim())
            if (inNote.text.toString().isNotBlank()) put("note", inNote.text.toString().trim())
        }
        val flags = JSONObject()
            .put("info", cbInfo.isChecked)
            .put("avatar", cbAvatar.isChecked)
            .put("face", cbFace.isChecked)
            .put("voiceprint", cbVoice.isChecked)
        val payload = JSONObject()
            .put("nickname", inNickname.text.toString().trim())
            .put("preferredCalling", inCalling.text.toString().trim())
            .put("bio", inBio.text.toString().trim())
            .put("likes", splitCsv(inLikes.text.toString()))
            .put("dislikes", splitCsv(inDislikes.text.toString()))
            .put("basicInfo", bi)
            .put("shareFlags", flags)
        if (!PhoneService.saveMyProfileCard(payload)) {
            Toast.makeText(this, "暂未连上电脑大脑", Toast.LENGTH_SHORT).show()
            return
        }
        Toast.makeText(this, "资料卡已保存", Toast.LENGTH_SHORT).show()
        if (openQrAfter) {
            switchMode("qr")
        }
    }

    private fun refreshFromService() {
        val p = PhoneTheme.palette(this)
        val d = resources.displayMetrics.density
        val stateMsg = PhoneService.myProfileCardState
        if (stateMsg != null) {
            val note = stateMsg.optString("note", "")
            if (note.isNotEmpty()) {
                statusLine.text = note
                statusLine.visibility = View.VISIBLE
            }
            val c = stateMsg.optJSONObject("card")
            if (c != null) {
                val nick = c.optString("nickname", "")
                val calling = c.optString("preferredCalling", "")
                val bio = c.optString("bio", "")
                if (!inNickname.hasFocus()) inNickname.setText(nick)
                if (!inCalling.hasFocus()) inCalling.setText(calling)
                if (!inBio.hasFocus()) inBio.setText(bio)
                if (!inLikes.hasFocus()) inLikes.setText(joinJsonArray(c.optJSONArray("likes")))
                if (!inDislikes.hasFocus()) inDislikes.setText(joinJsonArray(c.optJSONArray("dislikes")))
                val bi = c.optJSONObject("basicInfo")
                if (!inCity.hasFocus()) inCity.setText(bi?.optString("city", "").orEmpty())
                if (!inRole.hasFocus()) inRole.setText(bi?.optString("role", "").orEmpty())
                if (!inMbti.hasFocus()) inMbti.setText(bi?.optString("mbti", "").orEmpty())
                if (!inBirthday.hasFocus()) inBirthday.setText(bi?.optString("birthday", "").orEmpty())
                if (!inNote.hasFocus()) inNote.setText(bi?.optString("note", "").orEmpty())
                val sf = c.optJSONObject("shareFlags")
                cbInfo.isChecked = sf?.optBoolean("info", true) ?: true
                cbAvatar.isChecked = sf?.optBoolean("avatar", true) ?: true
                cbFace.isChecked = sf?.optBoolean("face", true) ?: true
                cbVoice.isChecked = sf?.optBoolean("voiceprint", true) ?: true

                val hasVp = c.optBoolean("hasVoiceprint", false)
                val vpSrc = c.optString("voiceprintSource", "none")
                voiceStatusBadge.text = if (hasVp) {
                    if (vpSrc == "card") "已就绪 · 资料卡自录" else "已就绪 · 复用本人声纹"
                } else {
                    "未录入"
                }
                voiceStatusBadge.setTextColor(if (hasVp) p.accent else p.textSecondary)
                voiceStatusBadge.background = PhoneTheme.roundBg(if (hasVp) p.accentSoft else p.elevated, if (hasVp) 0 else p.border, 99f, d)

                qrNameTv.text = nick.ifEmpty { calling.ifEmpty { "未命名资料卡" } }
                val subParts = ArrayList<String>()
                if (calling.isNotEmpty() && calling != nick) subParts.add("称呼：$calling")
                if (bio.isNotEmpty()) subParts.add(bio)
                qrSubTv.text = if (subParts.isNotEmpty()) subParts.joinToString(" · ") else "扫一扫录入头像、自拍、声纹与喜好"
            }
            val avaB64 = stateMsg.optString("avatarBase64", "")
            if (avaB64.isNotEmpty()) {
                decodeB64Bitmap(avaB64)?.let {
                    avatarPreview.setImageBitmap(it)
                    qrAvatarImg.setImageBitmap(it)
                }
            } else {
                avatarPreview.setImageDrawable(UiIcons.drawable(UiIcons.Kind.USER, p.textMuted, dp(28f), strokeDp = 1.6f, density = d))
                avatarPreview.scaleType = ImageView.ScaleType.CENTER
                qrAvatarImg.setImageDrawable(UiIcons.drawable(UiIcons.Kind.USER, p.textMuted, dp(22f), strokeDp = 1.6f, density = d))
                qrAvatarImg.scaleType = ImageView.ScaleType.CENTER
            }
            if (avaB64.isNotEmpty()) {
                avatarPreview.scaleType = ImageView.ScaleType.CENTER_CROP
                qrAvatarImg.scaleType = ImageView.ScaleType.CENTER_CROP
            }
            val faceB64 = stateMsg.optString("faceBase64", "")
            if (faceB64.isNotEmpty()) {
                facePreview.scaleType = ImageView.ScaleType.CENTER_CROP
                decodeB64Bitmap(faceB64)?.let { facePreview.setImageBitmap(it) }
            } else {
                facePreview.scaleType = ImageView.ScaleType.CENTER
                facePreview.setImageDrawable(UiIcons.drawable(UiIcons.Kind.CAMERA, p.textMuted, dp(26f), strokeDp = 1.6f, density = d))
            }
        }

        val pub = PhoneService.myProfileCardPublished
        if (pub != null) {
            val url = pub.optString("shareUrl", "").ifEmpty { pub.optString("inlineCode", "") }
            lastShareUrl = url
            if (url.isNotEmpty()) {
                try {
                    val bmp = BarcodeEncoder().encodeBitmap(url, BarcodeFormat.QR_CODE, dp(230f), dp(230f))
                    qrImage.setImageBitmap(bmp)
                    qrImage.visibility = View.VISIBLE
                    qrPlaceholder.visibility = View.GONE
                } catch (_: Exception) {}
                val isEmpty = pub.optBoolean("isEmpty", false)
                val modsArr = pub.optJSONArray("displayModules")
                qrModulesRow.removeAllViews()
                if (!isEmpty && modsArr != null && modsArr.length() > 0) {
                    for (i in 0 until minOf(4, modsArr.length())) {
                        val m = modsArr.optString(i).trim()
                        if (m.isEmpty()) continue
                        qrModulesRow.addView(TextView(this).apply {
                            text = m
                            textSize = 11.5f
                            setTextColor(p.accent)
                            setPadding(dp(9f), dp(4f), dp(9f), dp(4f))
                            background = PhoneTheme.roundBg(p.accentSoft, 0, 99f, d)
                        }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
                            marginEnd = if (i < minOf(4, modsArr.length()) - 1) dp(6f) else 0
                        })
                    }
                }
                qrMeta.text = if (isEmpty) {
                    "当前资料卡为空：对方扫码时会提示「对方还什么信息都没有填写哦」，不会写入信息"
                } else {
                    "二维码 15 分钟内有效 · 同一 Wi-Fi 下好友可直接竖屏扫码导入"
                }
            }
        }

        val prev = PhoneService.profileCardPreview
        if (prev != null) {
            previewBox.visibility = View.VISIBLE
            val ok = prev.optBoolean("ok", false)
            val empty = prev.optBoolean("empty", false)
            previewMsg.text = prev.optString("message", if (empty) "对方还什么信息都没有填写哦" else "")
            importActionsBox.removeAllViews()
            previewAvatarImg.visibility = View.GONE
            previewFaceImg.visibility = View.GONE
            if (!ok || empty) {
                previewDetail.text = if (empty) "未向你的桌宠添加任何人物记录。" else ""
            } else {
                val info = prev.optJSONObject("preview")
                val lines = ArrayList<String>()
                val nick = info?.optString("nickname", "").orEmpty()
                val calling = info?.optString("preferredCalling", "").orEmpty()
                val bio = info?.optString("bio", "").orEmpty()
                val likes = joinJsonArray(info?.optJSONArray("likes"))
                val dislikes = joinJsonArray(info?.optJSONArray("dislikes"))
                val vpCount = info?.optInt("voiceprintCount", 0) ?: 0
                if (nick.isNotEmpty()) lines.add("昵称：$nick")
                if (calling.isNotEmpty()) lines.add("希望称呼：$calling")
                if (bio.isNotEmpty()) lines.add("简介：$bio")
                if (likes.isNotEmpty()) lines.add("喜好：$likes")
                if (dislikes.isNotEmpty()) lines.add("不太聊：$dislikes")
                if (vpCount > 0) lines.add("声纹：已附带近场声纹 ×$vpCount")
                previewDetail.text = lines.joinToString("\n")
                val avaUrl = info?.optString("avatarDataUrl", "").orEmpty()
                if (avaUrl.contains(",")) {
                    decodeB64Bitmap(avaUrl.substringAfter(","))?.let {
                        previewAvatarImg.setImageBitmap(it)
                        previewAvatarImg.visibility = View.VISIBLE
                    }
                }
                val faceUrl = info?.optString("faceDataUrl", "").orEmpty()
                if (faceUrl.contains(",")) {
                    decodeB64Bitmap(faceUrl.substringAfter(","))?.let {
                        previewFaceImg.setImageBitmap(it)
                        previewFaceImg.visibility = View.VISIBLE
                    }
                }
                val matches = prev.optJSONArray("suggestedMatches")
                if (matches != null) {
                    for (i in 0 until matches.length()) {
                        val m = matches.optJSONObject(i) ?: continue
                        val pid = m.optInt("id", 0)
                        val plabel = m.optString("label", "")
                        if (pid > 0 && plabel.isNotEmpty()) {
                            lateinit var btnRef: LinearLayout
                            btnRef = iconActionBtn("合并到已有联系人「$plabel」", UiIcons.Kind.CHECK, primary = true, p = p, d = d) {
                                if (PhoneService.importProfileCard(lastScannedRaw, targetPersonId = pid)) {
                                    btnRef.isEnabled = false
                                    Toast.makeText(this, "正在导入资料卡…", Toast.LENGTH_SHORT).show()
                                } else {
                                    Toast.makeText(this, "暂未连上电脑大脑", Toast.LENGTH_SHORT).show()
                                }
                            }.first
                            importActionsBox.addView(btnRef, lpTop(6f))
                        }
                    }
                }
                lateinit var newBtnRef: LinearLayout
                newBtnRef = iconActionBtn("作为新人物录入", UiIcons.Kind.PLUS, primary = matches == null || matches.length() == 0, p = p, d = d) {
                    if (PhoneService.importProfileCard(lastScannedRaw, targetPersonId = null, label = nick.ifEmpty { calling })) {
                        newBtnRef.isEnabled = false
                        Toast.makeText(this, "正在导入资料卡…", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "暂未连上电脑大脑", Toast.LENGTH_SHORT).show()
                    }
                }.first
                importActionsBox.addView(newBtnRef, lpTop(6f))
            }
        }

        val imp = PhoneService.profileCardImportResult
        if (imp != null) {
            resultMsg.visibility = View.VISIBLE
            resultMsg.text = imp.optString("message", "")
            if (imp.optBoolean("ok", false)) {
                importActionsBox.removeAllViews()
            } else if (imp.optBoolean("empty", false) && imp !== lastHandledImportResult) {
                lastHandledImportResult = imp
                try { activeDialog?.dismiss() } catch (_: Exception) {}
                activeDialog = AlertDialog.Builder(this)
                    .setTitle("资料卡为空")
                    .setMessage(imp.optString("message", "对方还什么信息都没有填写哦"))
                    .setPositiveButton("知道了", null)
                    .show()
            }
        }
    }

    private fun sectionHeader(title: String, icon: UiIcons.Kind, p: PhoneTheme.Palette, d: Float): LinearLayout {
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(ImageView(this@ProfileCardActivity).apply {
                setImageDrawable(UiIcons.drawable(icon, p.accent, dp(16f), strokeDp = 1.85f, density = d))
            }, LinearLayout.LayoutParams(dp(16f), dp(16f)).apply { marginEnd = dp(7f) })
            addView(TextView(this@ProfileCardActivity).apply {
                text = title
                textSize = 14f
                setTypeface(null, Typeface.BOLD)
                setTextColor(p.textPrimary)
            })
        }
    }

    private fun buildPhotoCol(
        title: String,
        sub: String,
        img: ImageView,
        kind: String,
        icon: UiIcons.Kind,
        p: PhoneTheme.Palette,
        d: Float,
    ): LinearLayout {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(8f), dp(10f), dp(8f), dp(10f))
            background = PhoneTheme.roundBg(p.elevated, p.border, 13f, d)
        }
        col.addView(TextView(this).apply {
            text = title
            textSize = 12.5f
            setTypeface(null, Typeface.BOLD)
            setTextColor(p.textPrimary)
        })
        col.addView(TextView(this).apply {
            text = sub
            textSize = 11f
            setTextColor(p.textMuted)
            setPadding(0, dp(2f), 0, dp(7f))
        })
        col.addView(img, LinearLayout.LayoutParams(dp(88f), dp(88f)))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val pickBtn = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(9f), dp(6f), dp(9f), dp(6f))
            background = PhoneTheme.rippleRoundBg(p.ctaBg, p.accentSoft, 0, 9f, d)
            addView(ImageView(this@ProfileCardActivity).apply {
                setImageDrawable(UiIcons.drawable(icon, p.ctaInk, dp(12f), strokeDp = 1.85f, density = d))
            }, LinearLayout.LayoutParams(dp(12f), dp(12f)).apply { marginEnd = dp(4f) })
            addView(TextView(this@ProfileCardActivity).apply {
                text = "选图"
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(p.ctaInk)
            })
            setOnClickListener {
                pickingMediaKind = kind
                pickImage.launch("image/*")
            }
        }
        row.addView(pickBtn, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginEnd = dp(6f) })
        row.addView(TextView(this).apply {
            text = "清空"
            textSize = 12f
            setTextColor(p.textSecondary)
            setPadding(dp(9f), dp(6f), dp(9f), dp(6f))
            background = PhoneTheme.rippleRoundBg(p.surface, p.accentSoft, p.border, 9f, d)
            setOnClickListener {
                if (!PhoneService.setMyProfileCardMedia(kind, clear = true)) {
                    Toast.makeText(this@ProfileCardActivity, "暂未连上电脑大脑", Toast.LENGTH_SHORT).show()
                }
            }
        })
        col.addView(row, lpTop(8f))
        return col
    }

    private fun iconActionBtn(
        label: String,
        icon: UiIcons.Kind,
        primary: Boolean,
        p: PhoneTheme.Palette,
        d: Float,
        onClick: () -> Unit,
    ): Pair<LinearLayout, TextView> {
        val ink = if (primary) p.ctaInk else p.textPrimary
        val tv = TextView(this).apply {
            text = label
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ink)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(dp(12f), dp(10.5f), dp(12f), dp(10.5f))
            background = PhoneTheme.rippleRoundBg(
                if (primary) p.ctaBg else p.elevated,
                p.accentSoft,
                if (primary) 0 else p.border,
                12f,
                d,
            )
            addView(ImageView(this@ProfileCardActivity).apply {
                setImageDrawable(UiIcons.drawable(icon, ink, dp(15f), strokeDp = 1.85f, density = d))
            }, LinearLayout.LayoutParams(dp(15f), dp(15f)).apply { marginEnd = dp(6f) })
            addView(tv)
            setOnClickListener { onClick() }
        }
        return box to tv
    }

    private fun encodeResizedJpegBase64(uri: Uri, maxEdge: Int): String? {
        return try {
            val raw = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(raw, 0, raw.size, bounds)
            val rawLong = max(bounds.outWidth, bounds.outHeight)
            if (rawLong <= 0) return null
            var sample = 1
            while (rawLong / sample > maxEdge * 2) sample *= 2
            val decoded = BitmapFactory.decodeByteArray(
                raw,
                0,
                raw.size,
                BitmapFactory.Options().apply { inSampleSize = sample },
            ) ?: return null
            val exifOrient = try {
                ExifInterface(ByteArrayInputStream(raw)).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL,
                )
            } catch (_: Throwable) {
                ExifInterface.ORIENTATION_NORMAL
            }
            val rot = when (exifOrient) {
                ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                else -> 0f
            }
            val bmp = if (rot != 0f) {
                val m = Matrix().apply { postRotate(rot) }
                Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, m, true).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else decoded
            val scale = maxEdge.toFloat() / max(bmp.width, bmp.height).coerceAtLeast(1)
            val outBmp = if (scale < 1f) {
                Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt().coerceAtLeast(1), (bmp.height * scale).toInt().coerceAtLeast(1), true)
            } else bmp
            val baos = ByteArrayOutputStream()
            outBmp.compress(Bitmap.CompressFormat.JPEG, 82, baos)
            if (outBmp !== bmp) outBmp.recycle()
            bmp.recycle()
            Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
        } catch (_: Throwable) {
            null
        }
    }

    private fun decodeB64Bitmap(b64: String): Bitmap? = try {
        val bytes = Base64.decode(b64, Base64.DEFAULT)
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
    } catch (_: Exception) {
        null
    }

    private fun joinJsonArray(arr: JSONArray?): String {
        if (arr == null || arr.length() == 0) return ""
        val list = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i).trim()
            if (s.isNotEmpty()) list.add(s)
        }
        return list.joinToString("、")
    }

    private fun cardContainer(p: PhoneTheme.Palette, d: Float): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14f), dp(14f), dp(14f), dp(14f))
        background = PhoneTheme.roundBg(p.surface, p.border, 16f, d)
    }

    private fun labelTv(text: String, p: PhoneTheme.Palette, bold: Boolean = false): TextView = TextView(this).apply {
        this.text = text
        textSize = if (bold) 13.5f else 12f
        if (bold) setTypeface(null, Typeface.BOLD)
        setTextColor(if (bold) p.textPrimary else p.textSecondary)
    }

    private fun fieldInput(hint: String, p: PhoneTheme.Palette, d: Float, multiLine: Boolean = false): EditText = EditText(this).apply {
        this.hint = hint
        textSize = 13.5f
        setTextColor(p.textPrimary)
        setHintTextColor(p.textMuted)
        setPadding(dp(11f), dp(9f), dp(11f), dp(9f))
        background = PhoneTheme.roundBg(p.elevated, p.border, 10f, d)
        if (multiLine) {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 2
        } else {
            isSingleLine = true
        }
    }

    private fun makeCheckbox(label: String, p: PhoneTheme.Palette): CheckBox = CheckBox(this).apply {
        text = label
        textSize = 13f
        isChecked = true
        setTextColor(p.textPrimary)
    }

    private fun lpTop(dpVal: Float) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = dp(dpVal) }
    private fun lpBottom(dpVal: Float) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { bottomMargin = dp(dpVal) }
}
