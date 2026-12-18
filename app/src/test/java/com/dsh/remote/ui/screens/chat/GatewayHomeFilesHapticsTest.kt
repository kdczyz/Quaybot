package com.dsh.remote.ui.screens.chat

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.dsh.remote.gateway.BotModeModels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/**
 * 远程文件页交互震动回归：
 * - 点击文件夹进入目录触发震动；
 * - 点击下载按钮触发下载并震动。
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class GatewayHomeFilesHapticsTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun folderEnterAndDownloadTriggerHaptic() {
        val hapticEvents = mutableListOf<HapticFeedbackType>()
        var downloadedEntry: BotModeModels.HomeFileEntry? = null
        var lastListedPath: String? = null

        composeRule.setContent {
            CompositionLocalProvider(
                LocalHapticFeedback provides object : HapticFeedback {
                    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                        hapticEvents += hapticFeedbackType
                    }
                },
            ) {
                GatewayHomeFilesPage(
                    onListHomeFiles = { path ->
                        lastListedPath = path
                        val listing = if (path.isEmpty()) {
                            BotModeModels.HomeFilesListing(
                                path = "",
                                items = listOf(
                                    BotModeModels.HomeFileEntry(name = "Docs", kind = "dir", path = "Docs"),
                                    BotModeModels.HomeFileEntry(name = "readme.txt", kind = "file", size = 12, path = "readme.txt"),
                                ),
                            )
                        } else {
                            BotModeModels.HomeFilesListing(
                                path = path,
                                items = listOf(
                                    BotModeModels.HomeFileEntry(name = "report.pdf", kind = "file", size = 1024, path = "Docs/report.pdf"),
                                ),
                            )
                        }
                        Result.success(listing)
                    },
                    onFetchHomeFilesConfig = {
                        Result.success(BotModeModels.HomeFilesAccessConfig())
                    },
                    onSaveHomeFilesConfig = { _, _, _ ->
                        Result.success(BotModeModels.HomeFilesAccessConfig())
                    },
                    onPreviewHomeFile = {
                        Result.failure(IllegalStateException("not used"))
                    },
                    onDownloadHomeFile = { entry -> downloadedEntry = entry },
                    onDownloadHomeFolderZip = { _, _ -> },
                    downloadTasks = emptyMap(),
                    onOpenDownloaded = {},
                    onBack = {},
                )
            }
        }

        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText("Docs") and hasClickAction()).fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNode(hasText("Docs") and hasClickAction()).performClick()
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodes(hasText("report.pdf")).fetchSemanticsNodes().isNotEmpty()
        }

        assertEquals("Docs", lastListedPath)
        assertEquals(1, hapticEvents.size)
        assertEquals(HapticFeedbackType.TextHandleMove, hapticEvents.first())

        composeRule.onNodeWithContentDescription("下载到本机").performClick()
        composeRule.waitForIdle()

        assertTrue(downloadedEntry?.path == "Docs/report.pdf")
        assertEquals(2, hapticEvents.size)
    }
}
