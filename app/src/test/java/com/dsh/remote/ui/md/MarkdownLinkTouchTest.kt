package com.dsh.remote.ui.md

import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** 真机问题对应的实际 Compose 触摸测试：不是只检查注解存在。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class MarkdownLinkTouchTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `touching blue file reference invokes file handler`() {
        var opened: String? = null
        composeRule.setContent {
            MaterialTheme {
                SelectionContainer {
                    MarkdownBody(
                        md = "[下载 APK](<dist/QuayBot full.apk>)",
                        onLinkClick = { opened = it },
                    )
                }
            }
        }

        composeRule.onNodeWithText("下载 APK").performTouchInput { click(Offset(2f, 12f)) }

        composeRule.runOnIdle { assertEquals("dist/QuayBot full.apk", opened) }
    }

    @Test
    fun `touching web reference invokes external url handler`() {
        var opened: String? = null
        composeRule.setContent {
            MaterialTheme {
                SelectionContainer {
                    MarkdownBody(
                        md = "[Docs](https://example.com/docs)",
                        onLinkClick = { opened = it },
                    )
                }
            }
        }

        composeRule.onNodeWithText("Docs").performTouchInput { click(Offset(1f, 12f)) }

        composeRule.runOnIdle { assertEquals("https://example.com/docs", opened) }
    }
}
