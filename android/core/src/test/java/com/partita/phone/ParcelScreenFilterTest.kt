package com.partita.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParcelScreenFilterTest {

    @Test
    fun rejectsNonWhitelistedAndSensitiveScreens() {
        assertFalse(ParcelScreenFilter.isWhitelistedPackage("com.tencent.mm"))
        assertFalse(ParcelScreenFilter.isWhitelistedPackage("com.eg.android.AlipayGphone"))
        assertTrue(ParcelScreenFilter.isWhitelistedPackage("com.cainiao.wireless"))
        assertTrue(ParcelScreenFilter.isWhitelistedPackage("com.vivo.hiboard"))

        assertNull(
            ParcelScreenFilter.extractCleanParcelText(
                "com.tencent.mm",
                listOf("菜鸟驿站", "12-3-4088", "取件码"),
            ),
        )
        assertNull(
            ParcelScreenFilter.extractCleanParcelText(
                "com.cainiao.wireless",
                listOf("菜鸟驿站", "12-3-4088"),
                hasPasswordNode = true,
            ),
        )
        assertNull(
            ParcelScreenFilter.extractCleanParcelText(
                "com.cainiao.wireless",
                listOf("收银台", "确认支付", "12-3-4088"),
            ),
        )
    }

    @Test
    fun dropsPureCainiaoSplashAndOrchardAds() {
        val splashAd = listOf(
            "跳过广告 3s",
            "菜鸟果园",
            "免费领水果 0元领 2个碗",
            "欢乐赢红包",
            "摇一摇跳转第三方应用",
        )
        assertNull(ParcelScreenFilter.extractCleanParcelText("com.cainiao.wireless", splashAd))

        val vivoWeatherCard = listOf("今日天气 晴 22°C", "步数 4820 步", "日程：下午开会")
        assertNull(ParcelScreenFilter.extractCleanParcelText("com.vivo.hiboard", vivoWeatherCard))
    }

    @Test
    fun stripsCainiaoAdsAndKeepsRealParcels() {
        val messy = listOf(
            "查全网电商包裹 不漏取",
            "取包裹",
            "寄包裹",
            "裹酱积分",
            "万人团",
            "欢乐赢红包",
            "菜鸟回收",
            "2个碗",
            "查收2· 寄退0",
            "青石大学菜鸟驿站",
            "12-3-4088",
            "中通快递 尾号4088",
            "机械键盘键帽",
            "去取件",
            "8-1-2091",
            "顺丰速运",
            "降噪耳机保护套",
            "猜你喜欢",
            "窗框晾衣架免打孔",
            "券后 ¥9.9 马上抢",
            "已售 1.2万件",
            "赢现金",
        )
        val clean = ParcelScreenFilter.extractCleanParcelText("com.cainiao.wireless", messy)
        assertNotNull(clean)
        val text = clean!!
        assertTrue(text.contains("12-3-4088"))
        assertTrue(text.contains("机械键盘键帽"))
        assertTrue(text.contains("8-1-2091"))
        assertTrue(text.contains("降噪耳机保护套"))
        assertFalse(text.contains("裹酱积分"))
        assertFalse(text.contains("万人团"))
        assertFalse(text.contains("2个碗"))
        assertFalse(text.contains("窗框晾衣架"))
        assertFalse(text.contains("券后"))
        assertFalse(text.contains("赢现金"))

        assertEquals(ParcelScreenFilter.fingerprint(text), ParcelScreenFilter.fingerprint(text))
    }

    @Test
    fun acceptsVivoSuggestionExpressTrackingCard() {
        val vivoCard = listOf(
            "小V建议",
            "申通快递:773000011110739",
            "预计今日送达",
        )
        val clean = ParcelScreenFilter.extractCleanParcelText("com.vivo.hiboard", vivoCard)
        assertNotNull(clean)
        assertTrue(clean!!.contains("773000011110739"))
    }

    @Test
    fun stripsRealCainiaoChromeAndBottomPointsBanner() {
        val realStyle = listOf(
            "取包裹，",
            "同城闪送，5折",
            "查收3",
            "寄退0",
            "设置",
            "到站包裹 1件",
            "青石大学菜鸟驿站",
            "18-4-2099",
            "运单号查过的包裹",
            "圆通速递 | 已入站2天",
            "左滑查看更多",
            "备注",
            "隐藏",
            "删除",
            "身份码取件",
            "运输中 2件",
            "90%概率今天送达",
            "香辣海带零食礼盒",
            "申通快递 | 已离开云海市发往林州市",
            "13 小时后",
            "超时享权益消失",
            "立即激活",
            "相册，按钮",
            "积分当钱花，支付时可抵扣",
            "扫一扫，按钮",
            "发现",
            "new",
            "99+",
        )
        val clean = ParcelScreenFilter.extractCleanParcelText("com.cainiao.wireless", realStyle)
        assertNotNull(clean)
        val text = clean!!
        assertTrue(text.contains("18-4-2099"))
        assertTrue(text.contains("圆通速递 | 已入站2天"))
        assertTrue(text.contains("香辣海带零食礼盒"))
        assertFalse(text.contains("取包裹"))
        assertFalse(text.contains("同城闪送"))
        assertFalse(text.contains("左滑查看更多"))
        assertFalse(text.contains("超时享权益"))
        assertFalse(text.contains("积分当钱花"))
        assertFalse(text.contains("扫一扫"))
        assertTrue(text.contains("到站包裹 1件"))
        assertTrue(text.contains("查收3"))
    }

    @Test
    fun keepsCainiaoReconcileMarkersAndBlocksPostRecentAds() {
        val homeAfterPickup = listOf(
            "清旧物",
            "包裹星球",
            "查收 1",
            "菜鸟驿站",
            "青石大学菜鸟驿站",
            "12-3-4567",
            "示例零食礼盒_",
            "申通快递 | 已入站1天",
            "近日签收",
            "全部包裹，18件",
            "线上选车全程手机操作，车型丰富又齐全",
            "热门精选商品推荐",
        )
        val clean = ParcelScreenFilter.extractCleanParcelText("com.cainiao.wireless", homeAfterPickup)
        assertNotNull(clean)
        val text = clean!!
        assertTrue(text.contains("查收 1"))
        assertTrue(text.contains("12-3-4567"))
        assertTrue(text.contains("近日签收"))
        assertTrue(text.contains("全部包裹，18件"))
        assertFalse(text.contains("线上选车"))
        assertFalse(text.contains("热门精选"))
        assertFalse(text.contains("包裹星球"))

        val emptyHome = listOf(
            "查收 0",
            "近日签收",
            "全部包裹，19件",
        )
        val cleanEmpty = ParcelScreenFilter.extractCleanParcelText("com.cainiao.wireless", emptyHome)
        assertNotNull(cleanEmpty)
        assertTrue(cleanEmpty!!.contains("查收 0"))
        assertTrue(cleanEmpty.contains("近日签收"))
    }
}
