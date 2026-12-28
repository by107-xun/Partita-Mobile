package com.partita.phone

import java.security.MessageDigest

object ParcelScreenFilter {

    val WHITELISTED_PACKAGES: Set<String> = setOf(
        "com.cainiao.wireless",
        "com.sf.activity",
        "com.fcbox.hivebox",
        "com.zto.app",
        "com.yto.express",
        "com.sto.express",
        "com.yunda.client",
        "com.ems.client",
        "com.jtexpress.cn",
        "com.vivo.hiboard",
        "com.vivo.aiengine",
        "com.vivo.ai.copilot",
    )

    private val NEGATIVE_SCREEN_PACKAGES: Set<String> = setOf(
        "com.vivo.hiboard",
        "com.vivo.aiengine",
        "com.vivo.ai.copilot",
    )

    private val SENSITIVE_RE = Regex(
        "支付密码|输入密码|银行卡|cvv|身份证号|验证码|动态码|校验码|付款确认|确认支付|收银台|人脸验证|免密支付|绑定银行卡|实名认证",
        RegexOption.IGNORE_CASE,
    )

    private val AD_NOISE_RE = Regex(
        "(?:裹酱(?:积分)?|菜鸟果园|菜鸟回收|万人团|欢乐赢红包|赢现金|领现金|天天领|种树|浇水|领水果|领鸡蛋|免费领|0元领|1分购|盲盒|省钱卡|寄件立减|寄件券|寄件优惠|首单立减|满\\d+减\\d+|优惠券|神券|限时(?:秒杀|特惠|抢购|福利)|超值团购|拼团|砍价|瓜分|红包雨|抽奖|中奖|开会员|会员专享|白条|花呗|借钱|分期免息|低价好物|猜你喜欢|为你推荐|好物推荐|热销榜|百亿补贴|逛一逛|立即下载|点击下载|去看看|马上抢|立即领取|点击领取|拆红包|红包包裹|福利包裹|惊喜包裹|邀好友|积分(?:兑换|即将过期|清零|当钱花)|支付时可抵扣|超时享权益|立即激活|兑好礼|跳过广告|摇一摇(?:跳转|打开)?|广告$|推广$|赞助$|券后\\s*[¥￥]|到手价\\s*[¥￥]|[¥￥]\\s*\\d+(?:\\.\\d+)?|已售\\s*\\d+|月销\\s*\\d+|\\d+人付款|2个碗)",
        RegexOption.IGNORE_CASE,
    )

    private val CHROME_LINE_RE = Regex(
        "^(?:查全网电商包裹|不漏取|查全网电商包裹\\s*不漏取|搜索|取包裹|寄包裹|同城闪送.*|出库码|裹酱积分|万人团|欢乐赢红包|菜鸟回收|菜鸟果园|清旧物|旧物回收|包裹星球|搬家拉货|更多|寄退\\s*\\d+|设置|拼多多\\s*快速添加|快速添加|拼多多、抖音包裹不漏取.*|点击添加.*|全部包裹|全部|待取件|待收货|去取件|去寄件|身份码(?:取件)?|左滑查看更多|备注|隐藏|删除|运单号查过的包裹|.*，按钮|相册|扫一扫|发现|new|99\\+|\\d+\\s*小时后|\\d{1,3}%概率.*送达|预计(?:今|明|后)天.*送达|号\\s*号|5G\\s+5G.*|\\d{1,3}\\s+\\d{1,3}|\\d{2,3}\\.\\d{2,3}|淘|已接单|管家|首页|消息|我的|包裹|寄件|收起|复制|复制单号|联系驿站|联系快递员|分享|扫码取件|一键取件|\\d{1,2}:\\d{2})$",
        RegexOption.IGNORE_CASE,
    )

    // 菜鸟首页对账关键标记：保留供 PC 端识别「待取清单已完整枚举/已清零/被折叠」
    private val HOME_RECONCILE_MARKER_RE = Regex(
        "^(?:(?:到站包裹|待取包裹|待取件|在途包裹|运输中)\\s*\\d{1,2}\\s*件|查收\\s*\\d{1,2}(?:\\s*[·•]\\s*寄退\\s*\\d{1,2})?|近日签收|近期签收|历史包裹|全部包裹[，,\\s]*\\d{1,4}\\s*件|暂无待取(?:包裹|快递)?|暂无(?:待收|可取)?包裹|当前无待取|全部(?:包裹)?已取完|没有待取(?:包裹|快递)|展开(?:全部|更多)?|查看全部(?:\\s*\\d+\\s*件)?|还有\\s*\\d+\\s*[个件](?:包裹|待取)?)$",
        RegexOption.IGNORE_CASE,
    )

    private val POST_READY_BOUNDARY_RE = Regex(
        "^(?:近日签收|近期签收|历史包裹|全部包裹[，,\\s]*\\d{1,4}\\s*件)$",
    )

    private val AD_FEED_DIVIDER_RE = Regex(
        "^(?:猜你喜欢|为你推荐|好物推荐|精选好物|更多推荐|超值好物)$",
    )

    private val TRACKING_NO_RE = Regex(
        "(?<![A-Za-z0-9])(?:(?:SF|JD[A-Z]?|YT|JT|ZTO|STO|YD|DPK|EMS)\\d{10,16}|(?:75|78|73|77|43|46|31|98|97|11)\\d{11,13})(?![A-Za-z0-9])",
        RegexOption.IGNORE_CASE,
    )

    private val EXPLICIT_TRACKING_RE = Regex(
        "(?:运单号|快递单号|物流单号|快递号|单号)[：:\\s#]*[A-Za-z]{0,4}\\d{10,18}",
        RegexOption.IGNORE_CASE,
    )

    private val SHELF_PICKUP_RE = Regex(
        "(?<![0-9A-Za-z-])([A-Za-z]?\\d{1,3}[-－]\\d{1,3}[-－]\\d{2,5})(?![0-9A-Za-z-])",
    )

    private val EXPLICIT_PICKUP_RE = Regex(
        "(?:取件码|取货码|取件号|提货码|提取码)[为是：:\\s【\\[]*[A-Za-z0-9-]{4,14}",
    )

    private val HARD_STATUS_RE = Regex(
        "菜鸟驿站|丰巢|近邻宝|兔喜|妈妈驿站|快递柜|已签收|签收成功|办理签收|取件成功|包裹已取出|已入库|已入柜|待取件|正在派送|派送中|已揽收|运输中|已发往|尾号\\s*\\d{4}",
    )

    private val PICKED_UP_RE = Regex(
        "签收通知|包裹签收|办理签收|已签收|您签收了|取件成功|已取件|已出库|包裹已取出|签收成功",
    )

    fun isWhitelistedPackage(pkg: String): Boolean = pkg in WHITELISTED_PACKAGES

    fun isSensitiveScreen(rawLines: List<String>, hasPasswordNode: Boolean): Boolean {
        if (hasPasswordNode) return true
        return rawLines.any { SENSITIVE_RE.containsMatchIn(it) }
    }

    private fun lineHasHardId(line: String): Boolean {
        if (TRACKING_NO_RE.containsMatchIn(line) || EXPLICIT_TRACKING_RE.containsMatchIn(line)) return true
        val shelf = SHELF_PICKUP_RE.find(line)?.groupValues?.getOrNull(1)
        if (shelf != null && !shelf.startsWith("202") && !shelf.startsWith("203")) return true
        if (EXPLICIT_PICKUP_RE.containsMatchIn(line)) return true
        return false
    }

    fun extractCleanParcelText(
        pkg: String,
        rawLines: List<String>,
        hasPasswordNode: Boolean = false,
    ): String? {
        if (!isWhitelistedPackage(pkg)) return null
        val normalized = rawLines
            .map { it.replace(Regex("\\s+"), " ").trim() }
            .filter { it.isNotEmpty() && it.length <= 160 }
        if (normalized.isEmpty()) return null
        if (isSensitiveScreen(normalized, hasPasswordNode)) return null

        val joinedRaw = normalized.joinToString("\n")
        val anyHardIdRaw = normalized.any { lineHasHardId(it) }
        val anyPickedRaw = PICKED_UP_RE.containsMatchIn(joinedRaw)

        if (!anyHardIdRaw && !anyPickedRaw && AD_NOISE_RE.containsMatchIn(joinedRaw)) {
            val nonAdStatusLines = normalized.filter { !AD_NOISE_RE.containsMatchIn(it) && HARD_STATUS_RE.containsMatchIn(it) }
            if (nonAdStatusLines.isEmpty()) return null
        }

        val kept = ArrayList<String>(32)
        var inAdFeed = false
        var lastLine = ""
        for (line in normalized) {
            val lineClean = line.trimEnd('，', ',', '。', '、').trim()
            if (AD_FEED_DIVIDER_RE.matches(lineClean)) {
                inAdFeed = true
                continue
            }
            val hardId = lineHasHardId(line)
            val isHomeMarker = HOME_RECONCILE_MARKER_RE.matches(lineClean)
            if (POST_READY_BOUNDARY_RE.matches(lineClean)) {
                if (lineClean != lastLine && kept.size < 45) {
                    kept.add(lineClean)
                    lastLine = lineClean
                }
                // 保留「近日签收 / 全部包裹，N件」供对账，同时拦截其下方混入的推荐/选车广告
                inAdFeed = true
                continue
            }
            if (inAdFeed && !hardId && !isHomeMarker) continue
            if (!hardId && !isHomeMarker) {
                if (CHROME_LINE_RE.matches(lineClean)) continue
                if (AD_NOISE_RE.containsMatchIn(line) && !HARD_STATUS_RE.containsMatchIn(line)) continue
            }
            if (line == lastLine) continue
            kept.add(line)
            lastLine = line
            if (kept.size >= 45) break
        }
        if (kept.isEmpty()) return null

        val result = kept.joinToString("\n").take(2200).trim()
        val hasHardId = kept.any { lineHasHardId(it) }
        val hasStatus = HARD_STATUS_RE.containsMatchIn(result) || PICKED_UP_RE.containsMatchIn(result)
        val hasReconcileHome = kept.any { HOME_RECONCILE_MARKER_RE.matches(it.trimEnd('，', ',', '。', '、').trim()) }

        if (pkg in NEGATIVE_SCREEN_PACKAGES) {
            if (!hasHardId && !Regex("快递|驿站|丰巢|菜鸟|包裹").containsMatchIn(result)) return null
            if (!hasHardId && !PICKED_UP_RE.containsMatchIn(result)) return null
        } else {
            if (!hasHardId && !hasStatus && !hasReconcileHome) return null
        }

        return result
    }

    fun fingerprint(cleanText: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(cleanText.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(24)
    }
}
