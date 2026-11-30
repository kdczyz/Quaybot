package com.dsh.remote.ui.md

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.LinkAnnotation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 回复正文链接：文件路径必须像网页链接一样可点击，并进入 App 的文件处理流程。 */
class MarkdownLinkTest {

    @Test
    fun `host file link with spaces is clickable and preserves decoded target`() {
        var opened: String? = null
        val rendered = inlineMarkdown(
            src = "[下载 APK](</home/ubuntu/dist/QuayBot settings.apk>)",
            codeBg = Color.DarkGray,
            linkColor = Color.Blue,
            onLinkClick = { opened = it },
        )

        val links = rendered.getLinkAnnotations(0, rendered.length)
        assertEquals(1, links.size)
        val link = links.single().item
        assertTrue(link is LinkAnnotation.Clickable)
        link.linkInteractionListener?.onClick(link)
        assertEquals("/home/ubuntu/dist/QuayBot settings.apk", opened)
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

        rendered.getLinkAnnotations(0, rendered.length).single().item.let { link ->
            link.linkInteractionListener?.onClick(link)
        }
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
        val linkRange = rendered.getLinkAnnotations(0, rendered.length).single()

        val handled = dispatchMarkdownLinkAt(rendered, linkRange.start + 1)

        assertTrue(handled)
        assertEquals("dist/QuayBot full.apk", opened)
    }
}
