package com.dsh.remote.gateway

import com.dsh.remote.net.DshRpc
import com.dsh.remote.net.MemoryCookieJar
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.Executors

/**
 * BOT 页「一键安装 dsh-quay-bot 最新版」的版本解析与文案契约：
 * - `pluginManager/inspect` 成功时固定为 `name@version` 并带上回答的源仓库；
 * - 已安装未启用时标记 `alreadyInstalled`，让上层走启用而不是重新下载；
 * - 探测不可用时退化为不带版本号的 spec（npm `latest`），不阻断安装。
 */
class PluginBootstrapTest {

    /** 只回答 `POST /api/<endpoint>` 的最小 Typert 网关。 */
    private class FakeGateway(
        private val valueOf: (endpoint: String) -> JsonPayload,
    ) : Closeable {
        private val server = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        private val pool = Executors.newCachedThreadPool()
        @Volatile private var running = true
        val port: Int get() = server.localPort
        val endpoints = mutableListOf<String>()
        val bodies = mutableListOf<String>()

        init {
            pool.execute {
                while (running) {
                    val sock = runCatching { server.accept() }.getOrNull() ?: break
                    pool.execute {
                        sock.use { s ->
                            val input = BufferedInputStream(s.getInputStream())
                            val header = ByteArrayOutputStream()
                            var matched = 0
                            while (true) {
                                val b = input.read()
                                if (b < 0) return@use
                                header.write(b)
                                matched = when {
                                    (matched == 0 || matched == 2) && b == '\r'.code -> matched + 1
                                    matched == 1 && b == '\n'.code -> 2
                                    matched == 3 && b == '\n'.code -> 4
                                    else -> 0
                                }
                                if (matched == 4) break
                            }
                            val lines = header.toString("ISO_8859_1").split("\r\n")
                            val requestLine = lines.first().split(" ")
                            val path = requestLine.getOrNull(1).orEmpty()
                            val len = lines.drop(1).firstOrNull { it.startsWith("Content-Length:", true) }
                                ?.substringAfter(':')?.trim()?.toIntOrNull() ?: 0
                            val body = ByteArray(len)
                            var read = 0
                            while (read < len) {
                                val n = input.read(body, read, len - read)
                                if (n <= 0) break
                                read += n
                            }
                            val endpoint = path.removePrefix("/api/")
                            synchronized(this@FakeGateway) {
                                endpoints += endpoint
                                bodies += String(body, Charsets.UTF_8)
                            }
                            val payload = valueOf(endpoint)
                            val bytes = payload.text.toByteArray(Charsets.UTF_8)
                            s.getOutputStream().apply {
                                write(
                                    buildString {
                                        append("HTTP/1.1 ").append(payload.code).append(" OK\r\n")
                                        append("Content-Type: application/json\r\n")
                                        append("Content-Length: ").append(bytes.size).append("\r\n")
                                        append("Connection: close\r\n\r\n")
                                    }.toByteArray(Charsets.ISO_8859_1),
                                )
                                write(bytes)
                                flush()
                            }
                        }
                    }
                }
            }
        }

        override fun close() {
            running = false
            runCatching { server.close() }
            pool.shutdownNow()
        }
    }

    private data class JsonPayload(val code: Int = 200, val text: String)

    private fun rpcFor(server: FakeGateway): DshRpc = DshRpc(
        cookieProvider = { "dsh-auth-test=cookie123" },
        hostHeaderProvider = { "127.0.0.1:${server.port}" },
        localPort = server.port,
        cookieJar = MemoryCookieJar(),
        baseUrl = "http://127.0.0.1:${server.port}",
    )

    private fun envelope(valueJson: String): String =
        "{\"type\":\"server-response\",\"rpcId\":\"r1\",\"result\":{\"ok\":true,\"value\":$valueJson}}"

    @Test
    fun `resolveLatest pins the inspected version and keeps the answering registry`() = runBlocking {
        val server = FakeGateway {
            JsonPayload(
                text = envelope(
                    """
                    {
                      "status": "accepted",
                      "kind": "registry",
                      "name": "dsh-quay-bot",
                      "version": "1.0.1",
                      "description": "Bot mode for DeepSeek Harness",
                      "bundle": true,
                      "registry": "https://registry.npmjs.org/"
                    }
                    """.trimIndent(),
                ),
            )
        }
        server.use {
            val resolved = PluginBootstrap(rpcFor(server))
                .resolveLatest(BotModeModels.PLUGIN_PACKAGE)
                .getOrThrow()

            assertEquals("dsh-quay-bot@1.0.1", resolved.spec)
            assertEquals("1.0.1", resolved.version)
            assertEquals("https://registry.npmjs.org/", resolved.registry)
            assertEquals("Bot mode for DeepSeek Harness", resolved.description)
            assertEquals(false, resolved.alreadyInstalled)
            assertEquals(listOf("pluginManager/inspect"), server.endpoints)
            val args = Json.parseToJsonElement(server.bodies.single()).jsonObject["payload"]
                ?.jsonObject?.get("args")?.jsonObject
            assertEquals("dsh-quay-bot", args?.get("spec")?.jsonPrimitive?.content)
        }
    }

    @Test
    fun `resolveLatest marks an already installed plugin so the caller enables instead of downloading`() = runBlocking {
        val server = FakeGateway {
            JsonPayload(
                text = envelope(
                    """{"status":"refused","problem":"already-installed","reason":"dsh-quay-bot is already installed"}""",
                ),
            )
        }
        server.use {
            val resolved = PluginBootstrap(rpcFor(server))
                .resolveLatest(BotModeModels.PLUGIN_PACKAGE)
                .getOrThrow()
            assertTrue(resolved.alreadyInstalled)
            assertEquals("dsh-quay-bot", resolved.spec)
            assertNull(resolved.version)
        }
    }

    @Test
    fun `resolveLatest reports structural refusals with an actionable hint`() = runBlocking {
        val server = FakeGateway {
            JsonPayload(
                text = envelope(
                    """{"status":"refused","problem":"not-a-bundle","reason":"dsh-quay-bot declares no dsh.bundle"}""",
                ),
            )
        }
        server.use {
            val failure = PluginBootstrap(rpcFor(server))
                .resolveLatest(BotModeModels.PLUGIN_PACKAGE)
                .exceptionOrNull()
            assertNotNull(failure)
            val message = failure!!.message.orEmpty()
            assertTrue(message, message.contains("不是 DSH 插件包") || message.contains("dsh.bundle"))
        }
    }

    @Test
    fun `resolveLatest falls back to the plain spec when the registry answer is unusable`() = runBlocking {
        val server = FakeGateway {
            JsonPayload(text = envelope("""{"status":"refused","problem":"network","reason":"ETIMEDOUT"}"""))
        }
        server.use {
            val resolved = PluginBootstrap(rpcFor(server))
                .resolveLatest(BotModeModels.PLUGIN_PACKAGE)
                .getOrThrow()
            assertEquals("dsh-quay-bot", resolved.spec)
            assertNull(resolved.version)
            assertEquals(false, resolved.alreadyInstalled)
        }
    }

    @Test
    fun `resolveLatest degrades to the plain spec on an old gateway without the inspect endpoint`() = runBlocking {
        val server = FakeGateway {
            JsonPayload(code = 404, text = "not found")
        }
        server.use {
            val resolved = PluginBootstrap(rpcFor(server))
                .resolveLatest(BotModeModels.PLUGIN_PACKAGE)
                .getOrThrow()
            assertEquals("dsh-quay-bot", resolved.spec)
            assertNull(resolved.version)
        }
    }

    @Test
    fun `inspect null registry is read as no registry instead of the string null`() = runBlocking {
        // DSH 用 JSON null 表示「交给 pnpm 自己的配置」；把它透传成 "null" 会让网关报
        // `a registry must be an http(s) URL: null`，刚在真机上踩到过。
        val server = FakeGateway {
            JsonPayload(
                text = envelope(
                    """{"status":"accepted","kind":"registry","name":"dsh-quay-bot","version":"1.0.1","description":null,"bundle":true,"registry":null}""",
                ),
            )
        }
        server.use {
            val resolved = PluginBootstrap(rpcFor(server))
                .resolveLatest(BotModeModels.PLUGIN_PACKAGE)
                .getOrThrow()
            assertEquals("dsh-quay-bot@1.0.1", resolved.spec)
            assertEquals("1.0.1", resolved.version)
            assertNull(resolved.registry)
            assertNull(resolved.description)
        }
    }

    @Test
    fun `resolveInstalledLatest picks the latest tagged compatible version for updates`() = runBlocking {
        val server = FakeGateway {
            JsonPayload(
                text = envelope(
                    """
                    {
                      "status": "listed",
                      "installed": "1.0.27",
                      "registry": "https://registry.npmjs.org/",
                      "versions": [
                        { "version": "1.0.30", "tags": [], "prerelease": true, "bundle": true },
                        { "version": "1.0.29", "tags": ["latest"], "prerelease": false, "bundle": true },
                        { "version": "1.0.28", "tags": [], "prerelease": false, "bundle": true,
                          "incompatible": { "reason": "needs newer DSH" } }
                      ]
                    }
                    """.trimIndent(),
                ),
            )
        }
        server.use {
            val info = PluginBootstrap(rpcFor(server))
                .resolveInstalledLatest(BotModeModels.PLUGIN_PACKAGE)
                .getOrThrow()
            assertEquals("1.0.27", info.installedVersion)
            assertEquals("1.0.29", info.latestVersion)
            assertEquals("https://registry.npmjs.org/", info.registry)
            assertEquals(false, info.alreadyLatest)
            assertEquals(listOf("pluginManager/listVersions"), server.endpoints)
            val args = Json.parseToJsonElement(server.bodies.single()).jsonObject["payload"]
                ?.jsonObject?.get("args")?.jsonObject
            assertEquals("dsh-quay-bot", args?.get("name")?.jsonPrimitive?.content)
        }
    }

    @Test
    fun `resolveInstalledLatest reports already latest when npm lists no newer version`() = runBlocking {
        val server = FakeGateway {
            JsonPayload(
                text = envelope(
                    """{"status":"listed","installed":"1.0.28","registry":null,"versions":[]}""",
                ),
            )
        }
        server.use {
            val info = PluginBootstrap(rpcFor(server))
                .resolveInstalledLatest(BotModeModels.PLUGIN_PACKAGE)
                .getOrThrow()
            assertEquals("1.0.28", info.installedVersion)
            assertTrue(info.alreadyLatest)
            assertNull(info.latestVersion)
        }
    }

    @Test
    fun `registry url guard drops null placeholders before they reach pnpm`() {
        assertFalse(isHttpRegistryUrl(null))
        assertFalse(isHttpRegistryUrl(""))
        assertFalse(isHttpRegistryUrl("  "))
        assertFalse(isHttpRegistryUrl("null"))
        assertFalse(isHttpRegistryUrl("registry.npmjs.org"))
        assertTrue(isHttpRegistryUrl("https://registry.npmjs.org/"))
        assertTrue(isHttpRegistryUrl("http://127.0.0.1:4873"))
        assertTrue(isHttpRegistryUrl(" https://registry.npmmirror.com/ "))
    }

    @Test
    fun `install button copy covers every phase of the one click install`() {
        val idle = BotModeModels.BotPluginInstall()
        assertEquals("一键从 npm 安装 dsh-quay-bot 最新版", idle.buttonLabel)
        assertEquals("一键从 npm 安装 dsh-quay-bot v1.0.1", idle.copy(latestVersion = "1.0.1").buttonLabel)

        val installing = BotModeModels.BotPluginInstall(
            phase = BotModeModels.BotPluginInstallPhase.Installing,
            latestVersion = "1.0.1",
        )
        assertTrue(installing.busy)
        assertEquals("正在从 npm 安装 dsh-quay-bot v1.0.1…", installing.buttonLabel)

        val verifying = installing.copy(phase = BotModeModels.BotPluginInstallPhase.Verifying)
        assertTrue(verifying.busy)

        val done = installing.copy(phase = BotModeModels.BotPluginInstallPhase.Done)
        assertTrue(done.done)
        assertEquals(false, done.busy)
        assertEquals("重新连接 BOT 服务", done.buttonLabel)

        val failed = installing.copy(
            phase = BotModeModels.BotPluginInstallPhase.Failed,
            error = "网关宿主机缺少 pnpm 环境",
        )
        assertTrue(failed.failed)
        assertEquals("重新从 npm 安装 dsh-quay-bot 最新版", failed.buttonLabel)
    }
}