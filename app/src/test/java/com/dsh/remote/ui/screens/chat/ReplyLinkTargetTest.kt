package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 正文链接的分派边界：网页、宿主机文件和不支持的 scheme 各走各路。 */
class ReplyLinkTargetTest {

    @Test
    fun `web and custom schemes are not mistaken for host files`() {
        assertTrue(isExternalReplyLink("https://example.com/a.apk"))
        assertFalse(isHostFileReplyLink("https://example.com/a.apk"))
        assertFalse(isHostFileReplyLink("javascript:alert(1)"))
        assertFalse(isHostFileReplyLink("#section"))
    }

    @Test
    fun `absolute relative and resource paths are host files`() {
        assertTrue(isHostFileReplyLink("/home/ubuntu/dist/app.apk"))
        assertTrue(isHostFileReplyLink("dist/app.apk"))
        assertTrue(isHostFileReplyLink("~/dist/app.apk"))
        assertTrue(isHostFileReplyLink("file:///home/ubuntu/dist/app.apk"))
        assertTrue(isHostFileReplyLink("dsh-resource://file/absolute/home/ubuntu/app.apk"))
        assertTrue(isHostFileReplyLink("C:\\dist\\app.apk"))
    }

    @Test
    fun `file uri normalization decodes spaces and unicode`() {
        assertEquals(
            "/home/ubuntu/dist/设置 重构.apk",
            normalizeReplyFileTarget("file:///home/ubuntu/dist/%E8%AE%BE%E7%BD%AE%20%E9%87%8D%E6%9E%84.apk"),
        )
        assertEquals(
            "/home/ubuntu/dist/app.apk",
            normalizeReplyFileTarget("dsh-resource://file/absolute/home/ubuntu/dist/app.apk"),
        )
        assertEquals(
            "dist/app.apk",
            normalizeReplyFileTarget("dsh-resource://file/session/session-1/dist/app.apk"),
        )
    }
}
