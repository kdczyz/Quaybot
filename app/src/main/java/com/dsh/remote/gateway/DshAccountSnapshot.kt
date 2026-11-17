package com.dsh.remote.gateway

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * DSH account 系列 Remote 在 Android 上的客户端安全投影。
 * 原定义见当前安装版 @deepseek-ai/dsh-deepseek-account/types：
 * - getState → { status, links{usageUrl,topUpUrl}, attempt }
 * - getProfile(client) → { status:ready, value:{id,name,contact,avatarUrl} } | {status:failed} | null
 * - getBalance(client) → { status:ready, value:[{currency,balance}], bonusWallets:[...] } | ...
 */
object DshAccountSnapshot {
    data class Wallet(val currency: String, val balance: String)

    data class Value(
        val signedIn: Boolean,
        val name: String?,
        val contact: String?,
        val avatarUrl: String?,
        val recharge: List<Wallet>,
        val bonus: List<Wallet>,
        val usageUrl: String?,
        val topUpUrl: String?,
        val updatedAt: Long = System.currentTimeMillis(),
    ) {
        val displayName: String get() = name?.takeIf { it.isNotBlank() } ?: contact?.takeIf { it.isNotBlank() } ?: "DSH 账号"
        val displayContact: String get() = contact?.takeIf { it.isNotBlank() } ?: "—"
    }

    private val json = Json { ignoreUnknownKeys = true }

    fun parse(state: JsonObject?, profile: JsonObject?, balance: JsonObject?): Value {
        val status = state?.str("status")
        val links = state?.obj("links")
        val pv = profile?.takeIf { it.str("status") == "ready" }?.obj("value")
        val bv = balance?.takeIf { it.str("status") == "ready" }
        return Value(
            signedIn = status == "credential-stored",
            name = pv?.str("name"),
            contact = pv?.str("contact"),
            avatarUrl = pv?.str("avatarUrl"),
            recharge = wallets(bv?.get("value") as? JsonArray),
            bonus = wallets(bv?.get("bonusWallets") as? JsonArray),
            usageUrl = links?.str("usageUrl"),
            topUpUrl = links?.str("topUpUrl"),
        )
    }

    private fun wallets(arr: JsonArray?): List<Wallet> =
        arr.orEmpty().mapNotNull { item ->
            val o = item as? JsonObject ?: return@mapNotNull null
            val currency = o.str("currency") ?: return@mapNotNull null
            val b = o.str("balance") ?: return@mapNotNull null
            Wallet(currency, b)
        }

    private fun JsonObject.str(key: String): String? =
        this[key]?.let { runCatching { it.jsonPrimitive.content }.getOrNull() }
            ?.takeIf { it.isNotEmpty() && it != "null" }

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
}
