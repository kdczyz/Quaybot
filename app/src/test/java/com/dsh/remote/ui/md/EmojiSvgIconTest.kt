package com.dsh.remote.ui.md

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** :icon(name): 短码解析与矢量图标映射契约。 */
class EmojiSvgIconTest {

    @Test
    fun presentCodesParsesSupportedIconsInOrder() {
        assertEquals(
            listOf("wave", "smile", "heart"),
            EmojiSvgIcons.presentCodes("你好 :icon(wave): 大家好 :icon(smile): 爱你 :icon(heart):"),
        )
    }

    @Test
    fun presentCodesDeduplicatesAndIgnoresUnknown() {
        assertEquals(
            listOf("ok", "fire"),
            EmojiSvgIcons.presentCodes(":icon(ok): :icon(ok): :icon(not_a_real_icon): :icon(fire):"),
        )
    }

    @Test
    fun caseInsensitiveCodes() {
        assertEquals(listOf("wave"), EmojiSvgIcons.presentCodes(":icon(WAVE):"))
        assertTrue(EmojiSvgIcons.has("ThumbsUp"))
        assertFalse(EmojiSvgIcons.has("emoji"))
    }

    @Test
    fun inlineMarkdownConsumesIconPlaceholderNotRawText() {
        val result = inlineMarkdown(
            src = "你好 :icon(wave):",
            codeBg = androidx.compose.ui.graphics.Color.Transparent,
            linkColor = androidx.compose.ui.graphics.Color.Blue,
        )
        // appendInlineContent 会用一个占位符字符替换短码：短码不再以纯文本出现。
        assertFalse(":icon(" in result.text)
        assertTrue("你好" in result.text)
        // 解析出的图标集合能被渲染层拿到并构建 inlineContent。
        assertEquals(listOf("wave"), EmojiSvgIcons.presentCodes("你好 :icon(wave):"))
    }

    @Test
    fun noIconShortcodeLeavesTextUntouched() {
        val result = inlineMarkdown(
            src = "普通回复，没有图标",
            codeBg = androidx.compose.ui.graphics.Color.Transparent,
            linkColor = androidx.compose.ui.graphics.Color.Blue,
        )
        assertEquals("普通回复，没有图标", result.text)
    }
}
