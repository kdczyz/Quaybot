package com.dsh.remote.ui.md

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 回复正文链接：直接使用可点击文字控件，不再依赖 LinkAnnotation 覆盖层。 */
class MarkdownLinkTest {

    @Test
    fun `host file link with spaces is clickable without link overlay`() {
        val rendered = inlineMarkdown(
            src = "[下载 APK](</home/ubuntu/dist/QuayBot settings.apk>)",
            codeBg = Color.DarkGray,
            linkColor = Color.Blue,
            onLinkClick = {},
        )

        val links = rendered.getStringAnnotations(MARKDOWN_LINK_TAG, 0, rendered.length)
        assertEquals(1, links.size)
        assertEquals("/home/ubuntu/dist/QuayBot settings.apk", links.single().item)
        assertTrue("自定义链接不能再生成会抢触摸事件的覆盖层", rendered.getLinkAnnotations(0, rendered.length).isEmpty())
    }

    @Test
    fun `host file link keeps balanced parentheses in target`() {
        var opened: String? = null
        val rendered = inlineMarkdown(
            src = "[下载 APK](/home/ubuntu/dist/QuayBot(1).apk)",
            codeBg = Color.DarkGray,
            linkColor = Color.Blue,
            onLinkClick = { opened = it },
        )
        val range = rendered.getStringAnnotations(MARKDOWN_LINK_TAG, 0, rendered.length).single()

        assertTrue(dispatchMarkdownLinkAt(rendered, range.start + 1) { opened = it })
        assertEquals("/home/ubuntu/dist/QuayBot(1).apk", opened)
    }

    @Test
    fun `file link can be dispatched from a tapped text offset`() {
        var opened: String? = null
        val rendered = inlineMarkdown(
            src = "前缀 [下载 APK](<dist/QuayBot full.apk>) 后缀",
            codeBg = Color.DarkGray,
            linkColor = Color.Blue,
            onLinkClick = { opened = it },
        )
        val linkRange = rendered.getStringAnnotations(MARKDOWN_LINK_TAG, 0, rendered.length).single()

        val handled = dispatchMarkdownLinkAt(rendered, linkRange.start + 1) { opened = it }

        assertTrue(handled)
        assertEquals("dist/QuayBot full.apk", opened)
    }

    @Test
    fun `web link tap returns absolute url for external browser`() {
        var opened: String? = null
        val rendered = inlineMarkdown(
            src = "[项目主页](https://example.com/docs?a=1)",
            codeBg = Color.DarkGray,
            linkColor = Color.Blue,
            onLinkClick = { opened = it },
        )
        val range = rendered.getStringAnnotations(MARKDOWN_LINK_TAG, 0, rendered.length).single()

        assertTrue(dispatchMarkdownLinkAt(rendered, range.start) { opened = it })
        assertEquals("https://example.com/docs?a=1", opened)
    }

    @Test
    fun `near miss tap within two chars of the link still dispatches`() {
        var opened: String? = null
        val rendered = inlineMarkdown(
            src = "前缀 [下载 APK](<dist/QuayBot full.apk>)]（12月2日 新构建）",
            codeBg = Color.DarkGray,
            linkColor = Color.Blue,
            onLinkClick = { opened = it },
        )
        val range = rendered.getStringAnnotations(MARKDOWN_LINK_TAG, 0, rendered.length).single()

        assertTrue(dispatchMarkdownLinkAt(rendered, range.end + 1) { opened = it })
        assertEquals("dist/QuayBot full.apk", opened)
    }

    @Test
    fun `tap far from any link on another line stays inert`() {
        val rendered = inlineMarkdown(
            src = "[下载 APK](<dist/app.apk>)\n\n这里是没有任何链接的说明文字，说明文字足够长。",
            codeBg = Color.DarkGray,
            linkColor = Color.Blue,
            onLinkClick = { },
        )
        val tailOffset = rendered.indexOf("足够长") + 1

        assertEquals(false, dispatchMarkdownLinkAt(rendered, tailOffset) { })
    }

    @Test
    fun `path-like inline code becomes a clickable reference`() {
        val rendered = inlineMarkdown(
            src = "已备份到 `.fix-backups/20261202-standard-avatar-removal/`；旧包 `dist/archive/QuayBot-0.1.15-20261201-debug.apk`。",
            codeBg = Color.DarkGray,
            linkColor = Color.Blue,
            onLinkClick = { },
        )
        val links = rendered.getStringAnnotations(MARKDOWN_LINK_TAG, 0, rendered.length)

        assertEquals(2, links.size)
        assertEquals(".fix-backups/20261202-standard-avatar-removal/", links.first().item)
        assertEquals("dist/archive/QuayBot-0.1.15-20261201-debug.apk", links.last().item)
    }

    @Test
    fun `plain code tokens like sha or gradle tasks stay inert`() {
        val rendered = inlineMarkdown(
            src = "SHA：`d5f007fbaecad171e407f8c2aca47d70d4310524fff89ec23a434981d9127f49`；任务 `:app:compileDebugKotlin` 通过。",
            codeBg = Color.DarkGray,
            linkColor = Color.Blue,
            onLinkClick = { },
        )

        assertEquals(0, rendered.getStringAnnotations(MARKDOWN_LINK_TAG, 0, rendered.length).size)
    }

    @Test
    fun `inline code stays inert without a link handler`() {
        val rendered = inlineMarkdown(
            src = "产物 `dist/app-debug.apk` 已就绪。",
            codeBg = Color.DarkGray,
            linkColor = Color.Blue,
            onLinkClick = null,
        )

        assertEquals(0, rendered.getStringAnnotations(MARKDOWN_LINK_TAG, 0, rendered.length).size)
    }
}
