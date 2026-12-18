package com.dsh.remote.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * 侧边栏横向手势回归：
 * - 横向轮播（HorizontalPager）与横向滚动内容先消费手势时，根层不跟手收起/展开侧栏；
 * - 不支持横向滑动的普通内容/空白区仍保留侧栏跟手开合；
 * - 不能按「侧栏内容区」一刀切屏蔽所有横滑。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "mdpi")
@ConscryptMode(ConscryptMode.Mode.OFF)
class SidebarSwipeGestureTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun pagerAndHorizontalScrollTakePriorityWhilePlainContentStillSwipesSidebar() {
        var armedCount = 0
        var startedDirection = 0
        var deltaTotal = 0f
        var finishedCount = 0

        lateinit var pagerState: androidx.compose.foundation.pager.PagerState
        lateinit var rowScrollState: androidx.compose.foundation.ScrollState

        composeRule.setContent {
            pagerState = rememberPagerState(pageCount = { 3 })
            rowScrollState = rememberScrollState()
            Column(
                modifier = Modifier
                    .size(width = 320.dp, height = 400.dp)
                    .testTag("gesture-root")
                    .sidebarSwipeGesture(
                        key = Unit,
                        onSwipeArmed = { armedCount++ },
                        onSwipeStarted = { startedDirection = it },
                        onSwipeDelta = { deltaTotal += it },
                        onSwipeFinished = { _, wasSwiping -> if (wasSwiping) finishedCount++ },
                    ),
            ) {
                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier.size(width = 260.dp, height = 200.dp),
                ) { page ->
                    Box(Modifier.fillMaxWidth().height(200.dp))
                }
                Row(
                    modifier = Modifier
                        .size(width = 260.dp, height = 80.dp)
                        .horizontalScroll(rowScrollState),
                ) {
                    Box(Modifier.size(width = 600.dp, height = 80.dp))
                }
            }
        }

        // 在横向轮播上向左滑：由 Pager 自己翻页，不触发侧栏手势
        composeRule.onNodeWithTag("gesture-root").performTouchInput {
            swipe(
                start = Offset(200f, 100f),
                end = Offset(80f, 100f),
                durationMillis = 250,
            )
        }
        composeRule.waitUntil(timeoutMillis = 5_000) { pagerState.settledPage == 1 }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertEquals("横向轮播应自行翻页", 1, pagerState.settledPage)
            assertEquals("轮播横滑不应预挂载侧栏手势", 0, armedCount)
            assertEquals("轮播横滑不应启动侧栏手势", 0, startedDirection)
            assertEquals("轮播横滑不应带动侧栏位移", 0f, deltaTotal, 0f)
            assertEquals(0, finishedCount)
        }

        // 在可横向滚动显示全部内容的行上向左滑：由内容滚动，不触发侧栏手势
        composeRule.onNodeWithTag("gesture-root").performTouchInput {
            swipe(
                start = Offset(200f, 260f),
                end = Offset(80f, 260f),
                durationMillis = 250,
            )
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertTrue("横向滚动行应自行滚动", rowScrollState.value > 0)
            assertEquals(0, armedCount)
            assertEquals(0, startedDirection)
            assertEquals(0f, deltaTotal, 0f)
            assertEquals(0, finishedCount)
        }

        // 普通内容/空白区的横滑仍应能收合侧栏（不能一刀切屏蔽侧栏区域）
        composeRule.onNodeWithTag("gesture-root").performTouchInput {
            swipe(
                start = Offset(300f, 360f),
                end = Offset(240f, 360f),
                durationMillis = 250,
            )
        }
        composeRule.waitForIdle()
        composeRule.runOnIdle {
            assertTrue("普通内容区应启动侧栏手势", startedDirection < 0)
            assertTrue("普通内容区应带动侧栏位移", deltaTotal < 0f)
            assertTrue("普通内容区手势应正常收尾", finishedCount >= 1)
        }
    }
}
