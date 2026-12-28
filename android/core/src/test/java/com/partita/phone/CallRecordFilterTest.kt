package com.partita.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CallRecordFilterTest {
    @Test
    fun `classifies vendor call and app-call recording paths and ignores music`() {
        assertEquals("phone", CallRecordFilter.classifyCallRecordPath("Record/Call/", "张三(13800138000)_202612201805.m4a"))
        assertEquals("wechat", CallRecordFilter.classifyCallRecordPath("Record/AppCall/", "微信_20261220_180512.m4a"))
        assertEquals("qq", CallRecordFilter.classifyCallRecordPath("Record/AppCall/", "QQ_20261220_190000.m4a"))
        assertEquals("app", CallRecordFilter.classifyCallRecordPath("Record/AppCall/", "飞书_20261220_190000.m4a"))

        assertEquals("phone", CallRecordFilter.classifyCallRecordPath("MIUI/sound_recorder/call_rec/", "通话录音@王经理_20261220.mp3"))
        assertEquals("phone", CallRecordFilter.classifyCallRecordPath("Music/Recordings/Call Recordings/", "20261220_1805.aac"))
        assertEquals("phone", CallRecordFilter.classifyCallRecordPath("Sounds/CallRecord/", "13800138000_20261220.amr"))

        assertNull(CallRecordFilter.classifyCallRecordPath("Music/", "周杰伦-晴天.mp3"))
        assertNull(CallRecordFilter.classifyCallRecordPath("Download/", "讲座音频.m4a"))
        assertNull(CallRecordFilter.classifyCallRecordPath("Record/Call/", "mic-1797000000.m4a"))
        assertNull(CallRecordFilter.classifyCallRecordPath("Record/Call/", "readme.txt"))

        assertEquals("phone", CallRecordFilter.classifyCallRecordPath("", "20261220_1805.m4a", fromCustomTree = true))
        assertEquals("wechat", CallRecordFilter.classifyCallRecordPath("", "WeChat_20261220.m4a", fromCustomTree = true))
        assertNull(CallRecordFilter.classifyCallRecordPath("", "mic-123.m4a", fromCustomTree = true))
    }

    @Test
    fun `extracts wechat and qq call contact hints from notifications`() {
        val w1 = CallRecordFilter.extractCallHintFromNotification("com.tencent.mm", "同事甲", "邀请你进行语音通话")
        assertEquals("wechat", w1?.channel)
        assertEquals("同事甲", w1?.contact)

        val w2 = CallRecordFilter.extractCallHintFromNotification("com.tencent.mm", "微信", "正在与同学乙语音通话")
        assertEquals("wechat", w2?.channel)
        assertEquals("同学乙", w2?.contact)

        val q1 = CallRecordFilter.extractCallHintFromNotification("com.tencent.mobileqq", "同学丙", "QQ语音通话中 02:15")
        assertEquals("qq", q1?.channel)
        assertEquals("同学丙", q1?.contact)

        assertNull(CallRecordFilter.extractCallHintFromNotification("com.tencent.mm", "同事甲", "晚上吃什么"))
    }

    @Test
    fun `builds structured upload filename safely`() {
        val name = CallRecordFilter.buildCallUploadName("wechat", "微信_20261220_1805.m4a", "同事甲")
        assertTrue(name.startsWith("callrec__wechat__"))
        assertTrue(name.endsWith("__微信_20261220_1805.m4a"))
        assertEquals("callrec__phone__unknown__a.m4a", CallRecordFilter.buildCallUploadName("phone", "a.m4a", null))
    }
}
