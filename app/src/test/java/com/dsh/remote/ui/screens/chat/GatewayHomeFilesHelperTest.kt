package com.dsh.remote.ui.screens.chat

import com.dsh.remote.download.homeFileDownloadKey
import com.dsh.remote.gateway.BotModeModels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Calendar

class GatewayHomeFilesHelperTest {

    @Test
    fun `homeFolderChineseAlias maps common folders like reference UI`() {
        assertEquals("下载文件", homeFolderChineseAlias("Download"))
        assertEquals("下载文件", homeFolderChineseAlias("Downloads"))
        assertEquals("图片", homeFolderChineseAlias("Pictures"))
        assertEquals("文档", homeFolderChineseAlias("Documents"))
        assertEquals("桌面", homeFolderChineseAlias("Desktop"))
        assertNull(homeFolderChineseAlias("oua_classifier"))
    }

    @Test
    fun `homeFileBreadcrumbs builds root and nested segments`() {
        assertEquals(listOf("全部文件" to ""), homeFileBreadcrumbs(""))
        assertEquals(
            listOf(
                "全部文件" to "",
                "Documents" to "Documents",
                "Reports" to "Documents/Reports",
            ),
            homeFileBreadcrumbs("/Documents/Reports/"),
        )
    }

    @Test
    fun `formatHomeFileDate omits year for current year and includes year for past years`() {
        val now = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 17, 12, 0, 0) }.timeInMillis
        val sameYear = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 15, 9, 0, 0) }.timeInMillis
        val lastYear = Calendar.getInstance().apply { set(2025, Calendar.OCTOBER, 12, 9, 0, 0) }.timeInMillis

        assertEquals("12月15日", formatHomeFileDate(sameYear, now))
        assertEquals("2025年10月12日", formatHomeFileDate(lastYear, now))
        assertEquals("", formatHomeFileDate(0L, now))
    }

    @Test
    fun `filterAndSortHomeFiles hides dotfiles by default and sorts dirs first`() {
        val entries = listOf(
            BotModeModels.HomeFileEntry(name = ".hidden", kind = "file", size = 10, path = ".hidden"),
            BotModeModels.HomeFileEntry(name = "zeta.txt", kind = "file", size = 300, path = "zeta.txt"),
            BotModeModels.HomeFileEntry(name = "Download", kind = "dir", size = 0, path = "Download"),
            BotModeModels.HomeFileEntry(name = "alpha.pdf", kind = "file", size = 100, path = "alpha.pdf"),
        )

        val defaultSorted = filterAndSortHomeFiles(
            items = entries,
            showHidden = false,
            query = "",
            sortBy = HomeFilesSortKey.NAME,
            sortAsc = true,
            dirsFirst = true,
        )
        assertEquals(listOf("Download", "alpha.pdf", "zeta.txt"), defaultSorted.map { it.name })

        val byAlias = filterAndSortHomeFiles(
            items = entries,
            showHidden = false,
            query = "下载文件",
            sortBy = HomeFilesSortKey.NAME,
            sortAsc = true,
            dirsFirst = true,
        )
        assertEquals(listOf("Download"), byAlias.map { it.name })

        val withHidden = filterAndSortHomeFiles(
            items = entries,
            showHidden = true,
            query = "",
            sortBy = HomeFilesSortKey.SIZE,
            sortAsc = false,
            dirsFirst = false,
        )
        assertEquals(listOf("zeta.txt", "alpha.pdf", ".hidden", "Download"), withHidden.map { it.name })
    }

    @Test
    fun `homeFileDownloadKey normalizes whitespace`() {
        assertEquals("homefile:Docs/report.pdf", homeFileDownloadKey("  Docs/report.pdf "))
    }
}
