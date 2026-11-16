package com.dsh.remote.net

import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import java.util.concurrent.ConcurrentHashMap

/**
 * 进程内 CookieJar：launch token 在根路径兑换出的签名会话 cookie 存这里。
 *
 * 注意 authority 与 cookie 的对应关系：DSH 下发的 cookie 名是
 * `dsh-auth-<base64url(sha256(authority))>`，且只在 `Host` 匹配时被接受。
 * 隧道场景下我们访问的是 `127.0.0.1:<localPort>`，但发给网关的 `Host` 头是
 * `127.0.0.1:<remotePort>`——所以按「Host 头」而不是「URL 的 host」索引，避免取不到。
 */
class MemoryCookieJar : CookieJar {
    private val store = ConcurrentHashMap<String, MutableList<Cookie>>()

    /** 显式绑定的 Host 头（隧道场景）；为空则用 URL 的 host。 */
    @Volatile var authorityOverride: String? = null

    private fun key(url: HttpUrl): String = authorityOverride ?: url.host

    override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        val k = key(url)
        synchronized(store) {
            val list = store.getOrPut(k) { mutableListOf() }
            for (c in cookies) {
                list.removeAll { it.name == c.name }
                list += c
            }
        }
    }

    override fun loadForRequest(url: HttpUrl): List<Cookie> {
        val k = key(url)
        val list = store[k] ?: return emptyList()
        val now = System.currentTimeMillis()
        return synchronized(store) { list.filter { it.expiresAt > now } }
    }

    fun hasCookieFor(authority: String): Boolean {
        // 精确桶（authority 索引）
        store[authority]?.let { list ->
            val now = System.currentTimeMillis()
            if (list.any { it.expiresAt > now && it.name.startsWith("dsh-auth-") }) return true
        }
        // 兜底：任何桶里都行 —— cookie 的作用域由请求的 Host 头决定（隧道场景
        // 存储键是隧道端口，但请求带远端 Host 头时必须原样发出去），由 GatewayHttpClient 统一附加。
        val now = System.currentTimeMillis()
        return store.values.any { list -> list.any { it.expiresAt > now && it.name.startsWith("dsh-auth-") } }
    }

    /** 直接把响应头里的 cookie 按给定 authority 存桶（隧道场景权威键）。 */
    fun putFor(authority: String, cookies: List<Cookie>) {
        if (cookies.isEmpty()) return
        synchronized(store) {
            val list = store.getOrPut(authority) { mutableListOf() }
            for (c in cookies) {
                list.removeAll { it.name == c.name }
                list += c
            }
        }
    }

    fun anyAuthCookie(): Boolean {
        val now = System.currentTimeMillis()
        return store.values.any { list -> list.any { it.expiresAt > now && it.name.startsWith("dsh-auth-") } }
    }

    /** 拼出 "name=value; name2=value2" Cookie 头（取 dsh-auth-* 优先，任意桶）。 */
    fun loadAllAsHeader(): String? {
        val now = System.currentTimeMillis()
        val all = synchronized(store) {
            store.values.flatten().filter { it.expiresAt > now }
        }
        if (all.isEmpty()) return null
        val preferred = all.filter { it.name.startsWith("dsh-auth-") }
        val pick = preferred.ifEmpty { all }
        return pick.joinToString("; ") { "${it.name}=${it.value}" }
    }

    fun invalidate(host: String) { store.remove(host) }
    fun clear() { store.clear() }
}
