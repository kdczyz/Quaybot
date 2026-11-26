package com.dsh.remote.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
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
    /** 局域网直连分片桥接（存在且可达时优先替代 SSH 转发执行 RPC）。 */
    private val lanBridgeProvider: (() -> LanBridgeEndpoint?)? = null,
    /** 仅对显式勾选自签证书的网关放松 TLS 校验（默认关闭）。 */
    private val allowInsecureTls: Boolean = false,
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
        .apply {
            if (allowInsecureTls) {
                val tm = TlsSupport.trustAllManager()
                sslSocketFactory(TlsSupport.trustAllContext(tm).socketFactory, tm)
                hostnameVerifier(TlsSupport.acceptAllHostnames())
            }
        }
        .build()
    private val lanClient = OkHttpClient.Builder()
        .connectionPool(okhttp3.ConnectionPool(0, 1, TimeUnit.MILLISECONDS))
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()
    private val json = Json { ignoreUnknownKeys = true }

    private fun httpUrl(path: String): String {
        val base = baseUrl?.trimEnd('/')
        return if (base.isNullOrBlank()) "http://127.0.0.1:$localPort$path" else "$base$path"
    }

    /** DSH 的 Host fence 要求 Host 头与签发 cookie 的 authority 一致。 */
    private fun Request.Builder.auth(): Request.Builder = this
        .apply {
            val h = hostHeaderProvider()
            if (h.isNotBlank()) header("Host", h)
        }
        .apply { cookieProvider()?.let { header("Cookie", it) } }

    /** 原样返回 result.value，供返回 boolean / array 的端点使用。
     *  timeoutMs 同时作用于 OkHttp callTimeout、readTimeout 与 writeTimeout，
     *  避免插件安装等长耗时 RPC 被默认 35s readTimeout 提前掐断。
     *  遇到隧道闪断或 401/403 时，若 [retryOnTransportError] 为 true 则自动调用 [onRecoverLink] 无感恢复并重试一次。 */
    suspend fun callRaw(
        endpoint: String,
        args: JsonObject,
        timeoutMs: Long = 30_000,
        retryOnTransportError: Boolean = true,
    ): JsonElement = withContext(Dispatchers.IO) {
        val effectiveTimeout = timeoutMs.coerceAtLeast(1_000L)
        val callClient = client.newBuilder()
            .callTimeout(effectiveTimeout, TimeUnit.MILLISECONDS)
            .readTimeout(effectiveTimeout, TimeUnit.MILLISECONDS)
            .writeTimeout(effectiveTimeout, TimeUnit.MILLISECONDS)
            .build()
        val rpcId = UUID.randomUUID().toString()
        val bodyStr = buildJsonObject {
            put("type", "client-request")
            put("rpcId", rpcId)
            put("method", endpoint)
            put("payload", buildJsonObject { put("args", args) })
        }.toString()

        suspend fun attempt(allowRetry: Boolean): JsonElement {
            val lan = lanBridgeProvider?.invoke()
            if (lan != null) {
                val lanBody = buildString {
                    append("{\"targetPort\":")
                    append(lan.targetPort)
                    append(",\"path\":")
                    append(org.json.JSONObject.quote("/api/$endpoint"))
                    append(",\"cookie\":")
                    append(org.json.JSONObject.quote(cookieProvider().orEmpty()))
                    append(",\"body\":")
                    append(org.json.JSONObject.quote(bodyStr))
                    append('}')
                }
                val lanReq = Request.Builder()
                    .url("${lan.baseUrl}/rpc")
                    .header("Authorization", "Bearer ${lan.token}")
                    .header("Connection", "close")
                    .post(lanBody.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()
                val lanCallClient = lanClient.newBuilder()
                    .callTimeout(effectiveTimeout, TimeUnit.MILLISECONDS)
                    .readTimeout(effectiveTimeout, TimeUnit.MILLISECONDS)
                    .writeTimeout(effectiveTimeout, TimeUnit.MILLISECONDS)
                    .build()
                val (code, text) = try {
                    lanCallClient.newCall(lanReq).execute().use { r ->
                        val raw = r.body?.string() ?: ""
                        if (!r.isSuccessful) {
                            r.code to raw
                        } else {
                            val obj = json.parseToJsonElement(raw).jsonObject
                            val st = obj["status"]?.jsonPrimitive?.content?.toIntOrNull() ?: 502
                            val z = obj["z"]?.jsonPrimitive?.content
                            val decoded = if (z != null) {
                                val comp = android.util.Base64.decode(z, android.util.Base64.DEFAULT)
                                val inf = java.util.zip.Inflater()
                                inf.setInput(comp)
                                val out = java.io.ByteArrayOutputStream(comp.size * 4)
                                val buf = ByteArray(4096)
                                try {
                                    while (!inf.finished()) {
                                        val n = inf.inflate(buf)
                                        if (n == 0 && inf.needsInput()) break
                                        if (n > 0) out.write(buf, 0, n)
                                    }
                                } finally { inf.end() }
                                out.toString("UTF-8")
                            } else {
                                obj["body"]?.jsonPrimitive?.content ?: ""
                            }
                            st to decoded
                        }
                    }
                } catch (e: java.io.IOException) {
                    if (allowRetry && retryOnTransportError && onRecoverLink != null && onRecoverLink.invoke()) {
                        return attempt(allowRetry = false)
                    }
                    throw ProtocolException("RPC /api/$endpoint 连接失败/超时: ${e.message}")
                }
                val isAuthErr = code == 401 || code == 403
                val isGatewayErr = code == 502 || code == 504
                if ((isAuthErr || (isGatewayErr && retryOnTransportError)) &&
                    allowRetry && onRecoverLink != null && onRecoverLink.invoke()
                ) {
                    return attempt(allowRetry = false)
                }
                if (code != 200) throw ProtocolException("HTTP $code from /api/$endpoint: ${text.take(200)}")
                val root = json.parseToJsonElement(text).jsonObject
                when (val t = root["type"]?.jsonPrimitive?.content) {
                    // 当前网关（含 LAN Bridge 透传）统一返回 server-response，
                    // 结构为 {"type":"server-response","rpcId":…,"result":{"ok":…,"value":…}}，
                    // 与下方直连分支保持一致。
                    "server-response" -> {
                        val result = root["result"] as? JsonObject
                            ?: throw ProtocolException("server-response without result")
                        val ok = result["ok"]?.jsonPrimitive?.content == "true"
                        if (ok) {
                            return result["value"] ?: JsonNull
                        } else {
                            val err = result["error"] as? JsonObject
                            throw RpcError(
                                err?.get("code")?.jsonPrimitive?.content ?: "unknown",
                                err?.get("message")?.jsonPrimitive?.content ?: "unknown error",
                                err?.get("details") as? JsonObject ?: JsonObject(emptyMap()),
                            )
                        }
                    }
                    // 旧版网关帧格式兼容
                    "rpc-result" -> return root["payload"]?.jsonObject?.get("result") ?: JsonNull
                    "rpc-error" -> {
                        val err = root["payload"]?.jsonObject?.get("error")?.jsonObject
                        throw RpcError(
                            err?.get("code")?.jsonPrimitive?.content ?: "RPC_ERROR",
                            err?.get("message")?.jsonPrimitive?.content ?: "rpc error",
                            err?.get("details")?.jsonObject ?: JsonObject(emptyMap()),
                        )
                    }
                    else -> throw ProtocolException("unexpected rpc frame type: $t")
                }
            }
            val req = Request.Builder()
                .url(httpUrl("/api/$endpoint"))
                .auth()
                .post(bodyStr.toRequestBody("application/json".toMediaType()))
                .build()
            val resp = try {
                callClient.newCall(req).execute()
            } catch (e: java.io.IOException) {
                if (allowRetry && retryOnTransportError && onRecoverLink != null && onRecoverLink.invoke()) {
                    return attempt(allowRetry = false)
                }
                throw ProtocolException("RPC /api/$endpoint 连接失败/超时: ${e.message}")
            }
            return resp.use { r ->
                val text = r.body?.string() ?: ""
                val isAuthErr = r.code == 401 || r.code == 403
                val isGatewayErr = r.code == 502 || r.code == 504
                if ((isAuthErr || (isGatewayErr && retryOnTransportError)) &&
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
    suspend fun call(
        endpoint: String,
        args: JsonObject,
        timeoutMs: Long = 30_000,
        retryOnTransportError: Boolean = true,
    ): JsonObject = callRaw(endpoint, args, timeoutMs, retryOnTransportError) as? JsonObject ?: JsonObject(emptyMap())

    /**
     * 二进制附件型 Typert Remote 调用（如 `workspaceFiles/readBytes`）。
     * 对齐 DSH `dsh-client-connection` `parseBinaryResponse`：
     * - 成功时 Host 返回 `multipart/form-data`，包含 `metadata` JSON part 与 `attachments[].part` 二进制字节流；
     * - 失败或纯 JSON 响应时自动解析 `server-response` 错误并抛出 [RpcError]。
     * @return Pair(result.value 对象, partName -> 原始二进制字节)
     */
    suspend fun callBinary(
        endpoint: String,
        args: JsonObject,
        timeoutMs: Long = 30_000,
        retryOnTransportError: Boolean = true,
    ): Pair<JsonObject, Map<String, ByteArray>> = withContext(Dispatchers.IO) {
        val effectiveTimeout = timeoutMs.coerceAtLeast(1_000L)
        val callClient = client.newBuilder()
            .callTimeout(effectiveTimeout, TimeUnit.MILLISECONDS)
            .readTimeout(effectiveTimeout, TimeUnit.MILLISECONDS)
            .writeTimeout(effectiveTimeout, TimeUnit.MILLISECONDS)
            .build()
        val rpcId = UUID.randomUUID().toString()
        val bodyStr = buildJsonObject {
            put("type", "client-request")
            put("rpcId", rpcId)
            put("method", endpoint)
            put("payload", buildJsonObject { put("args", args) })
        }.toString()

        suspend fun attempt(allowRetry: Boolean): Pair<JsonObject, Map<String, ByteArray>> {
            val req = Request.Builder()
                .url(httpUrl("/api/$endpoint"))
                .auth()
                .post(bodyStr.toRequestBody("application/json".toMediaType()))
                .build()
            val resp = try {
                callClient.newCall(req).execute()
            } catch (e: java.io.IOException) {
                if (allowRetry && retryOnTransportError && onRecoverLink != null && onRecoverLink.invoke()) {
                    return attempt(allowRetry = false)
                }
                throw ProtocolException("RPC /api/$endpoint 连接失败/超时: ${e.message}")
            }
            return resp.use { r ->
                val isAuthErr = r.code == 401 || r.code == 403
                val isGatewayErr = r.code == 502 || r.code == 504
                if ((isAuthErr || (isGatewayErr && retryOnTransportError)) &&
                    allowRetry && onRecoverLink != null
                ) {
                    r.close()
                    if (onRecoverLink.invoke()) {
                        return@use attempt(allowRetry = false)
                    }
                }
                val contentType = r.header("Content-Type").orEmpty()
                val rawBytes = r.body?.bytes() ?: ByteArray(0)
                if (r.code != 200) {
                    val preview = String(rawBytes, Charsets.UTF_8).take(200)
                    throw ProtocolException("HTTP ${r.code} from /api/$endpoint: $preview")
                }
                if (contentType.substringBefore(';').trim().equals("multipart/form-data", ignoreCase = true)) {
                    val boundary = extractMultipartBoundary(contentType)
                        ?: throw ProtocolException("multipart response missing boundary")
                    val parts = parseMultipartFormData(rawBytes, boundary)
                    val metaBytes = parts["metadata"]
                        ?: throw ProtocolException("binary response missing metadata part")
                    val envelope = runCatching {
                        json.parseToJsonElement(String(metaBytes, Charsets.UTF_8)).jsonObject
                    }.getOrNull() ?: throw ProtocolException("invalid binary response metadata")
                    val result = envelope["result"] as? JsonObject
                        ?: throw ProtocolException("binary server-response without result")
                    val ok = result["ok"]?.jsonPrimitive?.content == "true"
                    if (!ok) {
                        val err = result["error"] as? JsonObject
                        throw RpcError(
                            err?.get("code")?.jsonPrimitive?.content ?: "unknown",
                            err?.get("message")?.jsonPrimitive?.content ?: "unknown error",
                            err?.get("details") as? JsonObject ?: JsonObject(emptyMap()),
                        )
                    }
                    val valueObj = result["value"] as? JsonObject ?: JsonObject(emptyMap())
                    val attachments = LinkedHashMap<String, ByteArray>()
                    val attList = envelope["attachments"] as? JsonArray
                    if (attList != null) {
                        for (el in attList) {
                            val ao = el as? JsonObject ?: continue
                            val partName = ao["part"]?.jsonPrimitive?.content ?: continue
                            val bin = parts[partName] ?: continue
                            attachments[partName] = bin
                        }
                    } else {
                        for ((k, v) in parts) {
                            if (k != "metadata") attachments[k] = v
                        }
                    }
                    valueObj to attachments
                } else {
                    val text = String(rawBytes, Charsets.UTF_8)
                    val decoded = runCatching { json.parseToJsonElement(text).jsonObject }.getOrNull()
                        ?: throw ProtocolException("invalid server-response envelope")
                    val result = decoded["result"] as? JsonObject
                        ?: throw ProtocolException("server-response without result")
                    val ok = result["ok"]?.jsonPrimitive?.content == "true"
                    if (ok) {
                        (result["value"] as? JsonObject ?: JsonObject(emptyMap())) to emptyMap()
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
        }

        attempt(allowRetry = true)
    }

    /** 下载外部 HTTP(S) 图片字节（不携带 DSH 网关 Cookie，带大小上限防 OOM）。 */
    suspend fun fetchExternalBytes(
        url: String,
        timeoutMs: Long = 20_000,
        maxBytes: Int = 12 * 1024 * 1024,
    ): ByteArray = withContext(Dispatchers.IO) {
        val extClient = client.newBuilder()
            .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .readTimeout(timeoutMs, TimeUnit.MILLISECONDS)
            .followRedirects(true)
            .build()
        val req = Request.Builder().url(url).get().build()
        extClient.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw ProtocolException("HTTP ${r.code} fetching image")
            val body = r.body ?: throw ProtocolException("empty image body")
            val contentLen = body.contentLength()
            if (contentLen > maxBytes) throw ProtocolException("图片过大（超过 ${maxBytes / 1024 / 1024}MB）")
            body.byteStream().use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n <= 0) break
                    total += n
                    if (total > maxBytes) throw ProtocolException("图片过大（超过 ${maxBytes / 1024 / 1024}MB）")
                    out.write(buf, 0, n)
                }
                out.toByteArray()
            }
        }
    }

    private fun extractMultipartBoundary(contentType: String): String? {
        val match = Regex("boundary=(\"([^\"]+)\"|([^;\\s]+))", RegexOption.IGNORE_CASE).find(contentType)
        return match?.groups?.get(2)?.value ?: match?.groups?.get(3)?.value
    }

    /** 字节级 multipart/form-data 解析器，保证二进制图片数据逐字节原样无损。 */
    private fun parseMultipartFormData(data: ByteArray, boundary: String): Map<String, ByteArray> {
        val delim = "--$boundary".toByteArray(Charsets.ISO_8859_1)
        val out = LinkedHashMap<String, ByteArray>()
        var pos = indexOfBytes(data, delim, 0)
        if (pos < 0) return out
        while (pos >= 0) {
            var partStart = pos + delim.size
            // 结束标记 "--"
            if (partStart + 1 < data.size && data[partStart] == '-'.code.toByte() && data[partStart + 1] == '-'.code.toByte()) {
                break
            }
            // 跳过边界后的 CRLF 或 LF
            if (partStart + 1 < data.size && data[partStart] == '\r'.code.toByte() && data[partStart + 1] == '\n'.code.toByte()) {
                partStart += 2
            } else if (partStart < data.size && data[partStart] == '\n'.code.toByte()) {
                partStart += 1
            }
            val nextDelim = indexOfBytes(data, delim, partStart)
            if (nextDelim < 0) break
            // 去掉下一个边界前的 CRLF 或 LF
            var partEnd = nextDelim
            if (partEnd >= partStart + 2 && data[partEnd - 2] == '\r'.code.toByte() && data[partEnd - 1] == '\n'.code.toByte()) {
                partEnd -= 2
            } else if (partEnd >= partStart + 1 && data[partEnd - 1] == '\n'.code.toByte()) {
                partEnd -= 1
            }
            // 切分 header 与 body
            val crlfSep = indexOfBytes(data, byteArrayOf(13, 10, 13, 10), partStart, partEnd)
            val lfSep = if (crlfSep < 0) indexOfBytes(data, byteArrayOf(10, 10), partStart, partEnd) else -1
            val (headerEnd, bodyStart) = when {
                crlfSep >= 0 -> crlfSep to (crlfSep + 4)
                lfSep >= 0 -> lfSep to (lfSep + 2)
                else -> -1 to -1
            }
            if (headerEnd >= partStart && bodyStart in partStart..partEnd) {
                val headers = String(data, partStart, headerEnd - partStart, Charsets.UTF_8)
                val nameMatch = Regex("name=\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(headers)
                val partName = nameMatch?.groupValues?.get(1)
                if (!partName.isNullOrBlank()) {
                    out[partName] = data.copyOfRange(bodyStart, partEnd)
                }
            }
            pos = nextDelim
        }
        return out
    }

    private fun indexOfBytes(haystack: ByteArray, needle: ByteArray, from: Int, to: Int = haystack.size): Int {
        if (needle.isEmpty() || from < 0 || to > haystack.size || to - from < needle.size) return -1
        val limit = to - needle.size
        val first = needle[0]
        var i = from
        while (i <= limit) {
            if (haystack[i] == first) {
                var matched = true
                for (j in 1 until needle.size) {
                    if (haystack[i + j] != needle[j]) {
                        matched = false
                        break
                    }
                }
                if (matched) return i
            }
            i++
        }
        return -1
    }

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
