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
/**
 * 密码箱登录方式枚举（与网关 `vault-login-method.js` 保持一致）。
 *
 * 填入密码前必须先选择登录方式；这些登录方式都会以提示词形式输入给 Agent。
 * 特殊规则：验证码登录只需输入账号，无需输入密码。
 */
enum class VaultLoginMethod(
    val id: String,
    val label: String,
    val requiresPassword: Boolean = true,
    val requiresCustom: Boolean = false,
    val accountPlaceholder: String = "账号 / 邮箱",
) {
    VERIFICATION_CODE(
        id = "verification_code",
        label = "验证码登录",
        requiresPassword = false,
        requiresCustom = false,
        accountPlaceholder = "手机号 / 邮箱 / 账号",
    ),
    EMAIL(
        id = "email",
        label = "邮箱登录",
        requiresPassword = true,
        requiresCustom = false,
        accountPlaceholder = "邮箱账号",
    ),
    PASSWORD(
        id = "password",
        label = "账号密码登录",
        requiresPassword = true,
        requiresCustom = false,
        accountPlaceholder = "账号 / 用户名",
    ),
    GOOGLE(
        id = "google",
        label = "Google登录",
        requiresPassword = true,
        requiresCustom = false,
        accountPlaceholder = "Google 邮箱账号",
    ),
    ICLOUD(
        id = "icloud",
        label = "iCloud登录",
        requiresPassword = true,
        requiresCustom = false,
        accountPlaceholder = "Apple ID / iCloud 邮箱",
    ),
    GITHUB(
        id = "github",
        label = "GitHub登录",
        requiresPassword = true,
        requiresCustom = false,
        accountPlaceholder = "GitHub 账号 / 邮箱",
    ),
    OTHER(
        id = "other",
        label = "其他登录",
        requiresPassword = true,
        requiresCustom = true,
        accountPlaceholder = "账号 / 邮箱 / 手机号",
    );

    companion object {
        fun fromId(raw: String?): VaultLoginMethod? {
            val clean = raw?.trim()?.lowercase().orEmpty()
            if (clean.isEmpty()) return null
            return entries.firstOrNull { it.id == clean }
        }

        fun formatLabel(methodId: String?, custom: String? = null): String {
            val method = fromId(methodId) ?: PASSWORD
            val cleanCustom = custom?.trim().orEmpty()
            return if (method == OTHER && cleanCustom.isNotEmpty()) {
                "其他登录（$cleanCustom）"
            } else {
                method.label
            }
        }
    }
}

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
        val loginMethodPrefill: String = "",
        val loginMethodCustomPrefill: String = "",
    )

    data class Stored(
        val entryId: String,
        val fingerprint: String,
        val username: String,
        val loginMethod: String = VaultLoginMethod.PASSWORD.id,
        val loginMethodCustom: String = "",
        val loginMethodLabel: String = VaultLoginMethod.PASSWORD.label,
        val hasPassword: Boolean = true,
        val loginPrompt: String = "",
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
            loginMethodPrefill = root.str("loginMethodPrefill"),
            loginMethodCustomPrefill = root.str("loginMethodCustomPrefill"),
        )
    }

    /**
     * 加密并提交账号密码及登录方式。密码 CharArray 在调用返回前被清零，
     * 明文不经过任何日志、不写入磁盘。验证码登录允许空密码（仅存账号与登录方式）。
     */
    suspend fun storeSecret(
        rpc: DshRpc,
        card: Card,
        username: String,
        password: CharArray,
        loginMethod: String = VaultLoginMethod.PASSWORD.id,
        loginMethodCustom: String = "",
        mode: String = "",
    ): Result<Stored> = runCatching {
        try {
            val method = VaultLoginMethod.fromId(loginMethod)
                ?: throw IllegalArgumentException("请先选择登录方式")
            val cleanCustom = if (method.requiresCustom) loginMethodCustom.trim().take(120) else ""
            if (method.requiresCustom && cleanCustom.isEmpty()) {
                throw IllegalArgumentException("请手动输入登录方式")
            }
            val cleanUser = username.trim().take(200)
            if (method.requiresPassword) {
                require(password.isNotEmpty()) { "密码不能为空" }
            } else {
                require(cleanUser.isNotEmpty()) { "验证码登录需要填写账号" }
            }
            val aesKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
            val iv = ByteArray(12).also { SecureRandom().nextBytes(it) }
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, aesKey, GCMParameterSpec(128, iv))
            cipher.updateAAD(card.cardId.toByteArray(Charsets.UTF_8))

            val plain = buildJsonObject {
                put("username", cleanUser)
                put("password", if (method.requiresPassword) String(password) else "")
                put("loginMethod", method.id)
                put("loginMethodCustom", cleanCustom)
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
                put("loginMethod", method.id)
                if (cleanCustom.isNotEmpty()) put("loginMethodCustom", cleanCustom)
                if (mode.isNotBlank()) put("mode", mode)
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
            val savedMethod = root.str("loginMethod").ifBlank { method.id }
            val savedCustom = root.str("loginMethodCustom").ifBlank { cleanCustom }
            val hasPassword = root["hasPassword"]?.jsonPrimitive?.content?.toBooleanStrictOrNull()
                ?: method.requiresPassword
            Stored(
                entryId = root.str("entryId"),
                fingerprint = root.str("fingerprint"),
                username = root.str("username").ifBlank { cleanUser },
                loginMethod = savedMethod,
                loginMethodCustom = savedCustom,
                loginMethodLabel = root.str("loginMethodLabel")
                    .ifBlank { VaultLoginMethod.formatLabel(savedMethod, savedCustom) },
                hasPassword = hasPassword,
                loginPrompt = root.str("loginPrompt"),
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
        "username_required" -> "验证码登录需要填写账号"
        "login_method_required", "invalid_login_method" -> "请先选择有效的登录方式"
        "login_method_custom_required" -> "请手动输入登录方式"
        "password_required_for_login_method" -> "切换为此登录方式需要设置密码"
        "no_password_for_login_method" -> "验证码登录未保存密码，无需填入密码"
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