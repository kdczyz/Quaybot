package com.dsh.remote.quayremote

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * QuayRemote 中转账号的轻量 API 客户端。
 * - [appLogin]：原生登录，邮箱 + 密码 + App 凭据，绕过浏览器人机验证（服务端用限速替代）；
 * - [fetchHosts]：带会话 Cookie 读取账号设备列表。
 * 明文密码只在登录那一次 POST 里发送给中转站，不落盘。
 */
class QuayRemoteClient(
    private val baseUrl: String = QuayRemoteModels.DEFAULT_BASE_URL,
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false)
        .build(),
) {
    /** App 凭据：与服务端 DSH_APP_LOGIN_KEY 一致。 */
    companion object {
        const val APP_KEY = "quaybot-native-app-2026-9f3a7c1d8e4b6a20"
    }

    /** 通用带 App 凭据的 POST，返回 (HTTP 状态, 响应体, Set-Cookie)。 */
    private suspend fun appPost(path: String, body: String): Triple<Int, String, String> = withContext(Dispatchers.IO) {
        val url = "${QuayRemoteModels.normalizeBaseUrl(baseUrl)}$path"
        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("X-QuayBot-App-Key", APP_KEY)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("User-Agent", "QuayBot")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                Triple(resp.code, resp.body?.string().orEmpty(), resp.headers.values("Set-Cookie").joinToString("; "))
            }
        }.getOrElse { Triple(0, "", "") }
    }

    /** 发邮箱验证码（purpose = register / reset）。 */
    suspend fun sendCode(email: String, purpose: String): QuayRemoteModels.SimpleResult {
        val (code, raw, _) = appPost("/api/auth/app-send-code", buildJson("email" to email.trim(), "purpose" to purpose))
        return QuayRemoteModels.parseSimpleResult(code, raw, "验证码已发送")
    }

    /** 注册账号，成功返回登录会话（Set-Cookie）。 */
    suspend fun register(email: String, code: String, password: String): QuayRemoteModels.LoginResult {
        val (_, raw, cookie) = appPost("/api/auth/app-register", buildJson("email" to email.trim(), "code" to code.trim(), "password" to password, "confirmPassword" to password))
        return QuayRemoteModels.parseLoginResponse(raw, cookie)
    }

    /** 找回/重置密码，成功返回登录会话（Set-Cookie）。 */
    suspend fun resetPassword(email: String, code: String, password: String): QuayRemoteModels.LoginResult {
        val (_, raw, cookie) = appPost("/api/auth/app-reset-password", buildJson("email" to email.trim(), "code" to code.trim(), "password" to password, "confirmPassword" to password))
        return QuayRemoteModels.parseLoginResponse(raw, cookie)
    }

    /** GitHub 深链回调拿到的临时票据 → 换取登录会话（Set-Cookie）。 */
    suspend fun consumeOAuthTicket(ticket: String): QuayRemoteModels.LoginResult {
        val (_, raw, cookie) = appPost("/api/auth/app-consume-oauth-ticket", buildJson("ticket" to ticket))
        return QuayRemoteModels.parseLoginResponse(raw, cookie)
    }

    /** GitHub 回调页展示的 6 位授权码 → 换取登录会话（深链失败时手动回填）。 */
    suspend fun consumeOAuthCode(code: String): QuayRemoteModels.LoginResult {
        val (_, raw, cookie) = appPost("/api/auth/app-consume-oauth-ticket", buildJson("code" to code.trim()))
        return QuayRemoteModels.parseLoginResponse(raw, cookie)
    }

    /** GitHub 授权 URL（系统浏览器打开）。app=1 让回调走 App 深链。 */
    fun githubAuthUrl(): String = "${QuayRemoteModels.normalizeBaseUrl(baseUrl)}/api/auth/github/start?app=1"

    /** GitHub 授权 URL（App 内 WebView 打开）。普通流程：回调设置 cookie 并跳 /devices。 */
    fun githubAuthUrlForWebView(): String = "${QuayRemoteModels.normalizeBaseUrl(baseUrl)}/api/auth/github/start"

    private fun buildJson(vararg pairs: Pair<String, String>): String =
        kotlinx.serialization.json.buildJsonObject {
            pairs.forEach { (k, v) -> put(k, kotlinx.serialization.json.JsonPrimitive(v)) }
        }.toString()

    /**
     * 原生账号登录：POST /api/auth/app-login。
     * 服务端用 App 凭据 + 每(IP,账号)失败限速替代浏览器 Turnstile。
     */
    suspend fun appLogin(email: String, password: String): QuayRemoteModels.LoginResult = withContext(Dispatchers.IO) {
        val url = "${QuayRemoteModels.normalizeBaseUrl(baseUrl)}/api/auth/app-login"
        val jsonBody = kotlinx.serialization.json.buildJsonObject {
            put("email", kotlinx.serialization.json.JsonPrimitive(email.trim()))
            put("password", kotlinx.serialization.json.JsonPrimitive(password))
        }.toString()
        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("X-QuayBot-App-Key", APP_KEY)
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("User-Agent", "QuayBot")
                .post(jsonBody.toRequestBody("application/json".toMediaType()))
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val setCookie = resp.headers.values("Set-Cookie").joinToString("; ")
                QuayRemoteModels.parseLoginResponse(body, setCookie)
            }
        }.getOrElse { e ->
            QuayRemoteModels.LoginResult(false, "", "", emptyList(), e.message ?: "网络请求失败")
        }
    }

    /**
     * 为账号名下某台设备换取短期免密绑定票据。
     */
    suspend fun fetchTicket(sessionCookie: String, hostId: String): QuayRemoteModels.TicketResult = withContext(Dispatchers.IO) {
        val token = QuayRemoteModels.parseSessionCookie(sessionCookie)
            ?: return@withContext QuayRemoteModels.TicketResult(false, "", "会话已过期，请重新登录")
        val url = "${QuayRemoteModels.normalizeBaseUrl(baseUrl)}/api/auth/app-ticket?hostId=${
            java.net.URLEncoder.encode(hostId, "UTF-8")
        }"
        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("Cookie", sessionCookie)
                .header("Accept", "application/json")
                .header("User-Agent", "QuayBot")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                QuayRemoteModels.parseTicketResponse(body)
            }
        }.getOrElse { e ->
            QuayRemoteModels.TicketResult(false, "", e.message ?: "网络请求失败")
        }
    }

    /**
     * 拉取账号下的设备列表。
     * @param sessionCookie 形如 `dsh_hub_user=<token>` 的完整 Cookie 串（可含其它 Cookie）
     */
    suspend fun fetchHosts(sessionCookie: String): QuayRemoteModels.HostsResult = withContext(Dispatchers.IO) {
        val token = QuayRemoteModels.parseSessionCookie(sessionCookie)
            ?: return@withContext QuayRemoteModels.HostsResult(false, "", "", emptyList(), "会话已过期，请重新登录")
        val url = "${QuayRemoteModels.normalizeBaseUrl(baseUrl)}/api/account/hosts"
        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("Cookie", sessionCookie)
                .header("Accept", "application/json")
                .header("User-Agent", "QuayBot")
                .get()
                .build()
            client.newCall(req).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                val parsed = QuayRemoteModels.parseHostsResponse(body)
                if (!resp.isSuccessful && parsed.ok) {
                    parsed.copy(ok = false, error = "HTTP ${resp.code}")
                } else {
                    parsed
                }
            }
        }.getOrElse { e ->
            QuayRemoteModels.HostsResult(false, "", "", emptyList(), e.message ?: "网络请求失败")
        }
    }
}
