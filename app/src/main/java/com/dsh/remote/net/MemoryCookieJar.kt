package com.dsh.remote.net

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import java.util.concurrent.ConcurrentHashMap

/**
 * 进程内 CookieJar（支持加密注册表持久化导入/导出）：
 * launch token 在根路径兑换出的签名会话 cookie 存这里。
 *
 * 注意 authority 与 cookie 的对应关系：DSH 下发的 cookie 名是
 * `dsh-auth-<base64url(sha256(authority))>`，且只在 `Host` 匹配时被接受。
 * 隧道场景下我们访问的是 `127.0.0.1:<localPort>`，但发给网关的 `Host` 头是
 * `127.0.0.1:<remotePort>`——所以按「Host 头」与「URL 的 host(:port)」多重索引，避免取不到。
 */
class MemoryCookieJar : CookieJar {
    private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

    @Serializable
    data class PersistedCookie(
        val authority: String = "",
        val name: String,
        val value: String,
        val domain: String,
        val path: String = "/",
        val expiresAt: Long,
        val secure: Boolean = false,
        val httpOnly: Boolean = true,
    )

    companion object {
        private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    }

    /** 显式绑定的 Host 头（隧道场景）；为空则用 URL 的 host。 */
    @Volatile var authorityOverride: String? = null

    private fun key(url: HttpUrl): String = authorityOverride ?: url.host

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val k = key(url)
        val hostPort = "${url.host}:${url.port}"
        synchronized(store) {
            for (bucketKey in listOf(k, url.host, hostPort).filter { it.isNotBlank() }.distinct()) {
                val list = store.getOrPut(bucketKey) { mutableListOf() }
                for (c in cookies) {
                    list.removeAll { it.name == c.name }
                    list += c
                }
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val now = System.currentTimeMillis()
        synchronized(store) {
            val candidates = listOfNotNull(
                authorityOverride,
                "${url.host}:${url.port}",
                url.host,
            ).filter { it.isNotBlank() }.distinct()
            for (k in candidates) {
                val list = store[k]?.filter { it.expiresAt > now }.orEmpty()
                if (list.isNotEmpty()) return list
            }
            // 兜底：每个连接使用独立 MemoryCookieJar，返回所有未过期 cookie（按 name 去重）
            val all = LinkedHashMap<String, Cookie>()
            for (list in store.values) {
                for (c in list) {
                    if (c.expiresAt > now) all[c.name] = c
                }
            }
            return all.values.toList()
        }
    }

    fun hasCookieFor(authority: String): Boolean {
        val now = System.currentTimeMillis()
        synchronized(store) {
            // 精确桶（authority 索引）
            store[authority]?.let { list ->
                if (list.any { it.expiresAt > now && it.name.startsWith("dsh-auth-") }) return true
            }
            // 兜底：任何桶里都行 —— cookie 的作用域由请求的 Host 头决定
            return store.values.any { list -> list.any { it.expiresAt > now && it.name.startsWith("dsh-auth-") } }
        }
    }

    /** 直接把响应头里的 cookie 按给定 authority 存桶（同时索引裸 host，防止 OkHttp 按 url.host 取不到）。 */
    fun putFor(authority: String, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val hostOnly = authority.substringBefore(':').trim()
        val keys = listOf(authority.trim(), hostOnly).filter { it.isNotBlank() }.distinct()
        synchronized(store) {
            for (k in keys) {
                val list = store.getOrPut(k) { mutableListOf() }
                for (c in cookies) {
                    list.removeAll { it.name == c.name }
                    list += c
                }
            }
        }
    }

    fun anyAuthCookie(): Boolean {
        val now = System.currentTimeMillis()
        return synchronized(store) {
            store.values.any { list -> list.any { it.expiresAt > now && it.name.startsWith("dsh-auth-") } }
        }
    }

    /** 拼出 "name=value; name2=value2" Cookie 头（取 dsh-auth-* 优先，任意桶，按 name 去重）。 */
    fun loadAllAsHeader(): String? {
        val now = System.currentTimeMillis()
        val all = synchronized(store) {
            val dedup = LinkedHashMap<String, Cookie>()
            for (list in store.values) {
                for (c in list) {
                    if (c.expiresAt > now) dedup[c.name] = c
                }
            }
            dedup.values.toList()
        }
        if (all.isEmpty()) return null
        val preferred = all.filter { it.name.startsWith("dsh-auth-") }
        val pick = preferred.ifEmpty { all }
        return pick.joinToString("; ") { "${it.name}=${it.value}" }
    }

    /** 导出当前未过期的 dsh-auth-* Cookie 为 JSON 字符串，供加密持久化落盘（切换网关/重启 App 免重兑）。 */
    fun exportJson(): String {
        val now = System.currentTimeMillis()
        val records = synchronized(store) {
            val dedup = LinkedHashMap<String, PersistedCookie>()
            for ((authority, list) in store.entries) {
                for (c in list) {
                    if (c.expiresAt > now && c.name.startsWith("dsh-auth-")) {
                        val existing = dedup[c.name]
                        // 优先保留带端口的完整 authority 键
                        val chosenAuth = if (existing != null && existing.authority.contains(':') && !authority.contains(':')) {
                            existing.authority
                        } else {
                            authority
                        }
                        dedup[c.name] = PersistedCookie(
                            authority = chosenAuth,
                            name = c.name,
                            value = c.value,
                            domain = c.domain,
                            path = c.path,
                            expiresAt = c.expiresAt,
                            secure = c.secure,
                            httpOnly = c.httpOnly,
                        )
                    }
                }
            }
            dedup.values.toList()
        }
        if (records.isEmpty()) return ""
        return runCatching { json.encodeToString(records) }.getOrDefault("")
    }

    /** 从持久化 JSON 恢复未过期的 dsh-auth-* Cookie。 */
    fun importJson(rawJson: String, defaultAuthority: String = "") {
        if (rawJson.isBlank()) return
        val records = runCatching { json.decodeFromString<List<PersistedCookie>>(rawJson) }.getOrNull() ?: return
        val now = System.currentTimeMillis()
        for (r in records) {
            if (r.expiresAt <= now || r.name.isBlank() || r.value.isBlank()) continue
            val hostOnly = (r.domain.ifBlank { defaultAuthority.substringBefore(':') })
                .substringBefore(':')
                .trim()
                .ifBlank { "127.0.0.1" }
            val cookie = runCatching {
                Cookie.Builder()
                    .name(r.name)
                    .value(r.value)
                    .domain(hostOnly)
                    .path(r.path.ifBlank { "/" })
                    .expiresAt(r.expiresAt)
                    .apply {
                        if (r.secure) secure()
                        if (r.httpOnly) httpOnly()
                    }
                    .build()
            }.getOrNull() ?: continue
            val authKey = r.authority.ifBlank { defaultAuthority }.ifBlank { hostOnly }
            putFor(authKey, listOf(cookie))
            if (defaultAuthority.isNotBlank() && defaultAuthority != authKey) {
                putFor(defaultAuthority, listOf(cookie))
            }
        }
    }

    fun invalidate(host: String) { store.remove(host) }
    fun clear() { store.clear() }
}
