package com.dsh.remote.ui.screens.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LeftSidebarSearchTest {

    @Test
    fun filtersSessionsByTitleAndCwdAndAutoExpandsMatchedFolders() {
        val folders = listOf(
            ReplicaFolder(
                id = "pinned",
                name = "置顶",
                expanded = false,
                sessions = listOf(
                    ReplicaSession(id = "s1", title = "修复输入栏深色样式", pinned = true, cwd = "/Users/dev/public-bot"),
                    ReplicaSession(id = "s2", title = "日常闲聊", pinned = true, cwd = "/Users/dev/notes"),
                ),
            ),
            ReplicaFolder(
                id = "/Users/dev/backend",
                name = "/Users/dev/backend",
                expanded = false,
                sessions = listOf(
                    ReplicaSession(id = "s3", title = "数据库索引排查", cwd = "/Users/dev/backend"),
                    ReplicaSession(id = "s4", title = "已归档旧任务", archived = true, cwd = "/Users/dev/backend"),
                ),
            ),
            ReplicaFolder(
                id = "archived",
                name = "已归档",
                expanded = false,
                sessions = listOf(
                    ReplicaSession(id = "s5", title = "历史网关调试", archived = true, cwd = "/Users/dev/public-bot"),
                ),
            ),
        )

        val byTitle = filterSidebarFolders(folders, "深色")
        assertEquals(1, byTitle.size)
        assertEquals(listOf("s1"), byTitle[0].sessions.map { it.id })
        assertTrue(byTitle[0].expanded)

        val byCwd = filterSidebarFolders(folders, "public-bot")
        assertEquals(listOf("pinned", "archived"), byCwd.map { it.id })
        assertTrue(byCwd.all { it.expanded })

        val blank = filterSidebarFolders(folders, "   ")
        assertEquals(3, blank.size)
    }

    @Test
    fun liquidCapsuleAnchoredAtBottomExpandsUpwardAndSymmetricallyMergingSideButtons() {
        val width = 700f
        val baseH = 156f
        val expandedH = 600f
        val gap = 30f
        val cornerExpanded = 66f

        val collapsed = computeLiquidCapsuleMetrics(width, baseH, expandedH, gap, cornerExpanded, 0f)
        assertEquals(78f, collapsed.leftCircleX, 0.01f)
        assertEquals(622f, collapsed.rightCircleX, 0.01f)
        assertEquals(186f, collapsed.pillLeft, 0.01f)
        assertEquals(514f, collapsed.pillRight, 0.01f)
        assertEquals(baseH, collapsed.pillBottom, 0.01f)
        assertEquals(0f, collapsed.bridgeStrength, 0.001f)
        assertEquals(1f, collapsed.sideIconAlpha, 0.001f)

        val mid = computeLiquidCapsuleMetrics(width, baseH, expandedH, gap, cornerExpanded, 0.30f)
        // 向两侧同时拉宽并产生液滴桥接，圆钮图标淡出并受表面张力向内靠拢
        assertTrue(mid.pillLeft < collapsed.pillLeft)
        assertTrue(mid.pillRight > collapsed.pillRight)
        assertEquals(width - mid.pillLeft, mid.pillRight, 0.05f)
        assertTrue(mid.bridgeStrength > 0.2f)
        assertTrue(mid.leftCircleX > collapsed.leftCircleX)
        assertTrue(mid.pillBottom > baseH && mid.pillBottom < expandedH)
        assertEquals(mid.pillBottom - mid.circleRadius, mid.circleCenterY, 0.01f)

        val expanded = computeLiquidCapsuleMetrics(width, baseH, expandedH, gap, cornerExpanded, 1f)
        assertEquals(0f, expanded.pillLeft, 0.01f)
        assertEquals(width, expanded.pillRight, 0.01f)
        assertEquals(0f, expanded.pillTop, 0.01f)
        assertEquals(expandedH, expanded.pillBottom, 0.01f)
        assertEquals(cornerExpanded, expanded.pillCorner, 0.01f)
        assertEquals(0f, expanded.sideIconAlpha, 0.001f)
        assertEquals(1f, expanded.panelContentAlpha, 0.001f)
    }
}
