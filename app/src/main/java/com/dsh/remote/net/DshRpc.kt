package com.dsh.remote.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import java.util.UUID

/**
 * Unary Typert Remote 调用（对齐 dsh-Go `DshHttpCarrier`/`DshRpc`）。
 *
 * POST /api/<endpoint>  application/json
 *   {"type":"client-request","rpcId":"<uuid>","method":"<endpoint>","payload":{"args":{…}}}
 * 200 {"type":"server-response","rpcId":"<uuid>","result":{"ok":true,"value":…}}
 *   或 {"result":{"ok":false,"error":{code,message,details}}}
 *
 * 业务/网关错误也是 HTTP 200；只有 401（cookie）/403（fence）用状态码。
 *
 * 除了 Typert 端点，还承载 `webServer` 的普通路由（如 dsh-host-open-in-app 的
 * `/open-in-app/apps`、`/open-in-app/open`）——它们同样要求签名 cookie 与 Host fence。
 */
class DshRpc(
    private val cookieProvider: () -> String?,
    /** 每次请求时读取当前 authority（网关重启后远端端口会变）。 */
    private val hostHeaderProvider: () -> String,
    private val localPort: Int,
    private val cookieJar: MemoryCookieJar,
    /** Remote Gateway 直连基址（含可能的子路径）；SSH 隧道模式为 null。 */
    private val baseUrl: String? = null,
    /**
     * 链路自愈钩子：当 RPC 遇到网络断开（IOException）或凭证/端口失效（HTTP 401/403）时，
     * 自动触发底层链路恢复（SSH 重连 + 刷新 Cookie + 更新 Host 头）并透明重试一次。
     */
    private val onRecoverLink: (suspend () -> Boolean)? = null,
) {
    class RpcError(
        val code: String,
        /** 未加前缀的原始 Host 报错信息。 */
        val detail: String,
        val details: JsonObject = JsonObject(emptyMap()),
    ) : Exception("$code: $detail")

    class ProtocolException(message: String) : Exception(message)

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    private fun httpUrl(path: String): String {
        val base = baseUrl?.trimEnd('/')
        return if (base.isNullOrBlank()) "http://127.0.0.1:$localPort$path" else "$base$path"
    }

    /** DSH 的 Host fence 要求 Host 头与签发 cookie 的 authority 一致。 */
    private fun Request.Builder.auth(): Request.Builder = this
        .header("Host", hostHeaderProvider())
        .apply { cookieProvider()?.let { header("Cookie", it) } }

    /** 原样返回 result.value，供返回 boolean / array 的端点使用。
     *  timeoutMs 通过 OkHttp callTimeout 生效：退后台后网关半开连接不再长时间挂起。
     *  遇到隧道闪断或 401/403 时，自动调用 [onRecoverLink] 无感恢复并透明重试一次。 */
    suspend fun callRaw(
        endpoint: String,
        args: JsonObject,
        timeoutMs: Long = 30_000,
    ): JsonElement = withContext(Dispatchers.IO) {
        val callClient = client.newBuilder()
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .build()
        val rpcId = UUID.randomUUID().toString()
        val bodyStr = buildJsonObject {
            put("type", "client-request")
            put("rpcId", rpcId)
            put("method", endpoint)
            put("payload", buildJsonObject { put("args", args) })
        }.toString()

        suspend fun attempt(allowRetry: Boolean): JsonElement {
            val req = Request.Builder()
                .url(httpUrl("/api/$endpoint"))
                .auth()
                .post(bodyStr.toRequestBody("application/json".toMediaType()))
                .build()
            val resp = try {
                callClient.newCall(req).execute()
            } catch (e: java.io.IOException) {
                if (allowRetry && onRecoverLink != null && onRecoverLink.invoke()) {
                    return attempt(allowRetry = false)
                }
                throw ProtocolException("RPC /api/$endpoint 连接失败/超时: ${e.message}")
            }
            return resp.use { r ->
                val text = r.body?.string() ?: ""
                if ((r.code == 401 || r.code == 403 || r.code == 502 || r.code == 504) &&
                    allowRetry && onRecoverLink != null
                ) {
                    r.close()
                    if (onRecoverLink.invoke()) {
                        return@use attempt(allowRetry = false)
                    }
                }
                if (r.code != 200) throw ProtocolException("HTTP ${r.code} from /api/$endpoint: ${text.take(200)}")
                val decoded = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                    ?: throw ProtocolException("invalid server-response envelope")
                if (decoded["type"]?.jsonPrimitive?.content != "server-response")
                    throw ProtocolException("invalid server-response envelope")
                val result = decoded["result"] as? JsonObject
                    ?: throw ProtocolException("server-response without result")
                val ok = result["ok"]?.jsonPrimitive?.content == "true"
                if (ok) {
                    result["value"] ?: JsonNull
                } else {
                    val err = result["error"] as? JsonObject
                    throw RpcError(
                        err?.get("code")?.jsonPrimitive?.content ?: "unknown",
                        err?.get("message")?.jsonPrimitive?.content ?: "unknown error",
                        err?.get("details") as? JsonObject ?: JsonObject(emptyMap()),
                    )
                }
            }
        }

        attempt(allowRetry = true)
    }

    /** 兼容既有调用：端点返回对象时取 value，其余返回空对象。 */
    suspend fun call(endpoint: String, args: JsonObject, timeoutMs: Long = 30_000): JsonObject =
        callRaw(endpoint, args, timeoutMs) as? JsonObject ?: JsonObject(emptyMap())

    /** webServer 普通路由 GET：成功返回 body，其它情况返回 null。 */
    suspend fun httpGet(path: String, accept: String = "application/json"): String? = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(httpUrl(path))
            .get()
            .header("Accept", accept)
            .auth()
            .build()
        runCatching {
            client.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
        }.getOrNull()
    }

    /** webServer 普通路由 POST(JSON)：返回状态码与响应体。 */
    suspend fun httpPostJson(path: String, body: String): Pair<Int, String?> = withContext(Dispatchers.IO) {
        val req = Request.Builder()
            .url(httpUrl(path))
            .auth()
            .header("Content-Type", "application/json")
            .post(body.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        runCatching {
            client.newCall(req).execute().use { r -> r.code to r.body?.string() }
        }.getOrDefault(0 to null)
    }

    companion object {
        fun JsonObject.str(key: String): String? =
            (this[key] as? JsonObject)?.get(key)?.let { it as? JsonObject }?.toString() ?: this[key]?.let {
                runCatching { it.jsonPrimitive.content }.getOrNull()
            }
    }
}
