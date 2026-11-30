package com.dsh.remote.gateway

import android.util.Base64
import com.dsh.remote.net.DshRpc
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.security.KeyFactory
import java.security.SecureRandom
import java.security.spec.MGF1ParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.OAEPParameterSpec
import javax.crypto.spec.PSource

/**
 * 密码箱客户端。
 *
 * 设计要点：
 * - 密码只在本机内存里存在一瞬间：AES-256-GCM 加密后立刻覆盖明文字节；
 * - 传输用卡片自带的一次性 RSA-3072 公钥封装会话密钥，服务端解完即丢弃私钥；
 * - 这里没有任何“读取密码”的方法 —— 服务端也没有，只有存入与填充。
 *
 * RSA 而不是 X25519：本项目 minSdk 26，只有 RSA-OAEP 是系统原生可用。
 */
object VaultClient {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    /** 兼容 bot 把标记包进反引号（`[vault-card:vc_x]`）或加了空格的情况。 */
    private val markerRegex = Regex("""`?\[\s*vault-card:\s*(vc_[a-z0-9]+)\s*]`?""")

    data class Card(
        val cardId: String,
        val origin: String,
        val originKind: String,
        val title: String,
        val usernamePrefill: String,
        val publicKeyPem: String,
        val expiresAt: Long,
    )

    data class Stored(
        val entryId: String,
        val fingerprint: String,
        val username: String,
    )

    /** 流式正文先做廉价子串判断；没有标记时不启动正则扫描。 */
    fun hasMarker(text: String): Boolean = text.contains("vault-card:")

    fun markersIn(text: String): List<String> =
        if (!hasMarker(text)) emptyList()
        else markerRegex.findAll(text).map { it.groupValues[1] }.distinct().toList()

    fun stripMarkers(text: String): String =
        if (!hasMarker(text)) text.trim() else markerRegex.replace(text, "").trim()

    suspend fun fetchCard(rpc: DshRpc, cardId: String): Result<Card> = runCatching {
        val encoded = java.net.URLEncoder.encode(cardId, "UTF-8")
        val res = rpc.httpCall(
            method = "GET",
            path = "/botmode/api/vault/card?cardId=$encoded",
            accept = "application/json",
            timeoutMs = 15_000,
        )
        val text = res.bodyString()
        val root = json.parseToJsonElement(text).jsonObject
        if (!res.isSuccessful || root["ok"]?.jsonPrimitive?.content == "false") {
            throw IllegalStateException(root["error"]?.jsonPrimitive?.content ?: "卡片不可用 (${res.code})")
        }
        Card(
            cardId = root.str("cardId").ifBlank { cardId },
            origin = root.str("origin"),
            originKind = root.str("originKind").ifBlank { "web" },
            title = root.str("title").ifBlank { root.str("origin") },
            usernamePrefill = root.str("usernamePrefill"),
            publicKeyPem = root.str("publicKey"),
            expiresAt = root["expiresAt"]?.jsonPrimitive?.content?.toLongOrNull() ?: 0L,
        )
    }

    /**
     * 加密并提交账号密码。密码 CharArray 在调用返回前被清零，
     * 明文不经过任何日志、不写入磁盘。
     */
    suspend fun storeSecret(
        rpc: DshRpc,
        card: Card,
        username: String,
        password: CharArray,
    ): Result<Stored> = runCatching {
        try {
            require(password.isNotEmpty()) { "密码不能为空" }
            val aesKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, aesKey, GCMParameterSpec(128, iv))
            cipher.updateAAD(card.cardId.toByteArray(Charsets.UTF_8))

            val plain = buildJsonObject {
                put("username", username)
                put("password", String(password))
            }.toString().toByteArray(Charsets.UTF_8)
            val sealed = try {
                cipher.doFinal(plain)
            } finally {
                plain.fill(0)
            }
            val tagSize = 16
            val cipherText = sealed.copyOfRange(0, sealed.size - tagSize)
            val tag = sealed.copyOfRange(sealed.size - tagSize, sealed.size)

            val publicKey = parsePublicKey(card.publicKeyPem)
            val rsa = Cipher.getInstance("RSA/ECB/OAEPWithSHA-256AndMGF1Padding")
            rsa.init(
                Cipher.ENCRYPT_MODE,
                publicKey,
                OAEPParameterSpec("SHA-256", "MGF1", MGF1ParameterSpec.SHA256, PSource.PSpecified.DEFAULT),
            )
            val wrapped = rsa.doFinal(aesKey.encoded)

            val payload = buildJsonObject {
                put("cardId", card.cardId)
                put("wrappedKey", b64(wrapped))
                put("iv", b64(iv))
                put("ct", b64(cipherText))
                put("tag", b64(tag))
            }.toString().toByteArray(Charsets.UTF_8)
            val res = rpc.httpCall(
                method = "POST",
                path = "/botmode/api/vault/entry",
                body = payload,
                contentType = "application/json",
                accept = "application/json",
                timeoutMs = 20_000,
            )
            val text = res.bodyString()
            val root = json.parseToJsonElement(text).jsonObject
            if (!res.isSuccessful || root["ok"]?.jsonPrimitive?.content == "false") {
                throw IllegalStateException(errorText(root["error"]?.jsonPrimitive?.content, res.code))
            }
            Stored(
                entryId = root.str("entryId"),
                fingerprint = root.str("fingerprint"),
                username = root.str("username"),
            )
        } finally {
            password.fill('\u0000')
        }
    }

    private fun JsonObject.str(key: String): String =
        this[key]?.jsonPrimitive?.content ?: ""

    private fun errorText(code: String?, status: Int): String = when (code) {
        "card_expired" -> "卡片已过期，请让 bot 重新发送"
        "key_unwrap_failed" -> "密钥封装失败，请重新发送卡片"
        "decrypt_failed" -> "加密数据校验失败，请重新发送卡片"
        "password_required" -> "密码不能为空"
        null, "" -> "存入失败 ($status)"
        else -> "存入失败：$code"
    }

    private fun parsePublicKey(pem: String) = KeyFactory.getInstance("RSA").generatePublic(
        X509EncodedKeySpec(
            Base64.decode(
                pem.replace("-----BEGIN PUBLIC KEY-----", "")
                    .replace("-----END PUBLIC KEY-----", "")
                    .replace("\n", "")
                    .replace("\r", "")
                    .trim(),
                Base64.DEFAULT,
            )
        )
    )

    private fun b64(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
}