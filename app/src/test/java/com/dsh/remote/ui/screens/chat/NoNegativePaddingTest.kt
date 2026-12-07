package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

/**
 * 回归守卫：Compose 的 Modifier.padding 不接受负值（会抛 IllegalArgumentException 崩溃）。
 * 曾因「耗时显示上移」写成 padding(top = (-3).dp) 导致发送消息后 running 时渲染即闪退。
 * 这里扫描聊天 UI 源码，禁止任何 negative padding 再次混入。
 */
class NoNegativePaddingTest {

    @Test
    fun chatUiHasNoNegativeDpPadding() {
        val roots = listOf(
            File("src/main/java/com/dsh/remote/ui/screens/chat"),
            File("src/main/java/com/dsh/remote/ui/md"),
        ).filter { it.exists() }
        assertFalse("未找到 UI 源码目录，守卫失效", roots.isEmpty())

        // 匹配 padding(...) 内出现的 (-数字).dp
        val negativePadding = Regex("""padding\([^)]*\(\s*-\d+(?:\.\d+)?\)\s*\.dp""")
        val offenders = mutableListOf<String>()
        roots.forEach { root ->
            root.walkTopDown().filter { it.isFile && it.extension == "kt" }.forEach { f ->
                val text = f.readText()
                if (negativePadding.containsMatchIn(text)) {
                    offenders += f.relativeTo(File("src/main/java")).path
                }
            }
        }
        assertFalse(
            "禁止负 padding（会崩溃，用 offset 代替）：$offenders",
            offenders.isNotEmpty(),
        )
    }
}
