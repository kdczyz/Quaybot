package com.dsh.remote.update

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class GitHubReleaseCheckerTest {

    private val mixedReleasesJson = """
        [
          {
            "tag_name": "local-dsh-v0.3.0-rc.2",
            "name": "本机 DSH v0.3.0-rc.2",
            "body": "本机引擎预构建整包",
            "draft": false,
            "prerelease": false,
            "html_url": "https://github.com/kdczyz/dsh-quaybot/releases/tag/local-dsh-v0.3.0-rc.2",
            "published_at": "2026-05-02T10:00:00Z",
            "assets": [
              {
                "name": "manifest.json",
                "browser_download_url": "https://github.com/kdczyz/dsh-quaybot/releases/download/local-dsh-v0.3.0-rc.2/manifest.json",
                "size": 1024
              }
            ]
          },
          {
            "tag_name": "local-dsh-latest",
            "name": "本机 DSH 预构建整包",
            "body": "",
            "draft": false,
            "prerelease": false,
            "html_url": "https://github.com/kdczyz/dsh-quaybot/releases/tag/local-dsh-latest",
            "published_at": "2026-05-02T09:00:00Z",
            "assets": []
          },
          {
            "tag_name": "v0.54.0-rc.1",
            "name": "QuayBot v0.54.0-rc.1",
            "body": "预发布测试版",
            "draft": false,
            "prerelease": true,
            "html_url": "https://github.com/kdczyz/dsh-quaybot/releases/tag/v0.54.0-rc.1",
            "published_at": "2026-05-03T10:00:00Z",
            "assets": [
              {
                "name": "QuayBot-0.54.0-rc.1-release.apk",
                "browser_download_url": "https://github.com/kdczyz/dsh-quaybot/releases/download/v0.54.0-rc.1/QuayBot-0.54.0-rc.1-release.apk",
                "size": 31000000
              }
            ]
          },
          {
            "tag_name": "v0.55.0",
            "name": "QuayBot v0.55.0 Draft",
            "body": "草稿",
            "draft": true,
            "prerelease": false,
            "html_url": "https://github.com/kdczyz/dsh-quaybot/releases/tag/v0.55.0",
            "published_at": "2026-05-04T10:00:00Z",
            "assets": [
              {
                "name": "QuayBot-0.55.0-release.apk",
                "browser_download_url": "https://github.com/kdczyz/dsh-quaybot/releases/download/v0.55.0/QuayBot-0.55.0-release.apk",
                "size": 32000000
              }
            ]
          },
          {
            "tag_name": "v0.52.10",
            "name": "QuayBot v0.52.10",
            "body": "## 更新内容\n- 新增应用更新检查模块\n- 修复若干已知问题",
            "draft": false,
            "prerelease": false,
            "html_url": "https://github.com/kdczyz/dsh-quaybot/releases/tag/v0.52.10",
            "published_at": "2026-05-01T12:30:00Z",
            "assets": [
              {
                "name": "QuayBot-0.52.10-devlog.apk",
                "browser_download_url": "https://github.com/kdczyz/dsh-quaybot/releases/download/v0.52.10/QuayBot-0.52.10-devlog.apk",
                "size": 34000000
              },
              {
                "name": "QuayBot-0.52.10-debug.apk",
                "browser_download_url": "https://github.com/kdczyz/dsh-quaybot/releases/download/v0.52.10/QuayBot-0.52.10-debug.apk",
                "size": 33000000
              },
              {
                "name": "QuayBot-0.52.10-full.apk",
                "browser_download_url": "https://github.com/kdczyz/dsh-quaybot/releases/download/v0.52.10/QuayBot-0.52.10-full.apk",
                "size": 32000000
              },
              {
                "name": "QuayBot-0.52.10-release.apk",
                "browser_download_url": "https://github.com/kdczyz/dsh-quaybot/releases/download/v0.52.10/QuayBot-0.52.10-release.apk",
                "size": 28500000
              },
              {
                "name": "QuayBot-0.52.10-release.apk.sha256",
                "browser_download_url": "https://github.com/kdczyz/dsh-quaybot/releases/download/v0.52.10/QuayBot-0.52.10-release.apk.sha256",
                "size": 96
              }
            ]
          },
          {
            "tag_name": "v0.52.3",
            "name": "QuayBot v0.52.3",
            "body": "旧版本",
            "draft": false,
            "prerelease": false,
            "html_url": "https://github.com/kdczyz/dsh-quaybot/releases/tag/v0.52.3",
            "published_at": "2026-04-20T08:00:00Z",
            "assets": [
              {
                "name": "QuayBot-0.52.3.apk",
                "browser_download_url": "https://github.com/kdczyz/dsh-quaybot/releases/download/v0.52.3/QuayBot-0.52.3.apk",
                "size": 27000000
              }
            ]
          }
        ]
    """.trimIndent()

    @Test
    fun `filters out local-dsh drafts and prereleases and picks highest client apk release`() {
        val latest = GitHubReleaseChecker.parseLatestClientRelease(
            rawJson = mixedReleasesJson,
            currentBuildType = "release",
        )
        assertNotNull(latest)
        assertEquals("v0.52.10", latest!!.tagName)
        assertEquals("0.52.10", latest.versionName)
        assertEquals("QuayBot-0.52.10-release.apk", latest.apkAsset?.name)
        assertEquals("QuayBot-0.52.10-release.apk.sha256", latest.sha256Asset?.name)
        assertEquals("2026-05-01", GitHubReleaseChecker.formatPublishedDate(latest.publishedAt))
    }

    @Test
    fun `prefers full apk when current build type is full`() {
        val latest = GitHubReleaseChecker.parseLatestClientRelease(
            rawJson = mixedReleasesJson,
            currentBuildType = "full",
        )
        assertNotNull(latest)
        assertEquals("QuayBot-0.52.10-full.apk", latest!!.apkAsset?.name)
        assertNull(latest.sha256Asset)
    }

    @Test
    fun `never selects devlog apk as client update package`() {
        val onlyDevlog = listOf(
            AppReleaseAsset("QuayBot-0.53.0-devlog.apk", "https://example.com/devlog.apk"),
        )
        assertNull(GitHubReleaseChecker.selectBestApkAsset(onlyDevlog, "release"))
    }

    @Test
    fun `semantic version comparison handles multi-digit and prerelease tags`() {
        assertTrue(GitHubReleaseChecker.isNewerVersion("0.52.10", "0.52.3"))
        assertTrue(GitHubReleaseChecker.isNewerVersion("v0.53.0", "0.52.3"))
        assertTrue(GitHubReleaseChecker.isNewerVersion("0.52.3", "0.52.3-rc.1"))
        assertTrue(GitHubReleaseChecker.isNewerVersion("0.52.3", "0.52.3-devlog"))
        assertTrue(GitHubReleaseChecker.isNewerVersion("0.52.3-rc.2", "0.52.3-rc.1"))
        assertFalse(GitHubReleaseChecker.isNewerVersion("0.52.3", "0.52.3"))
        assertFalse(GitHubReleaseChecker.isNewerVersion("0.1.40", "0.52.3"))
        assertFalse(GitHubReleaseChecker.isNewerVersion("0.52.3-rc.1", "0.52.3"))
    }

    @Test
    fun `notification summary strips markdown and falls back cleanly`() {
        val release = GitHubReleaseChecker.parseLatestClientRelease(mixedReleasesJson)!!
        val summary = release.notificationSummary("0.52.3")
        assertTrue(summary.contains("更新内容"))
        assertTrue(summary.contains("新增应用更新检查模块"))

        val emptyNotes = release.copy(releaseNotes = "")
        assertEquals(
            "当前版本 v0.52.3，点击查看更新内容并安装",
            emptyNotes.notificationSummary("0.52.3"),
        )
    }

    @Test
    fun `candidate download urls prioritize china mirrors and fallback to github`() {
        val raw = "https://github.com/kdczyz/dsh-quaybot/releases/download/v0.53.0/QuayBot-0.53.0-release.apk"
        val urls = AppUpdateDownloader.candidateDownloadUrls(raw)
        assertTrue(urls.size >= 2)
        assertTrue(urls.first().second.startsWith("https://gh-proxy.com/https://github.com/"))
        assertEquals(raw, urls.last().second)
    }

    @Test
    fun `hasZipMagic validates apk header and rejects html error pages`() {
        val tmpApk = File.createTempFile("test-update-", ".apk")
        val tmpHtml = File.createTempFile("test-error-", ".apk")
        try {
            tmpApk.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00))
            tmpHtml.writeText("<html><body>502 Bad Gateway</body></html>")
            assertTrue(AppUpdateDownloader.hasZipMagic(tmpApk))
            assertFalse(AppUpdateDownloader.hasZipMagic(tmpHtml))
        } finally {
            tmpApk.delete()
            tmpHtml.delete()
        }
    }
}
