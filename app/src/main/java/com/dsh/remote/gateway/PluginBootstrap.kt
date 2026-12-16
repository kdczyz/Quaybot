package com.dsh.remote.gateway

import com.dsh.remote.net.DshRpc
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * BOT 模式插件（[BotModeModels.PLUGIN_PACKAGE] = `dsh-quay-bot`）的自举安装支持。
 *
 * BOT 页发现网关没有 `/botmode/api/…`（即插件未安装或未启用）时，客户端先通过
 * `pluginManager/inspect` 向网关询问注册表里的最新版本，再交给
 * `pluginManager/installBundle` 安装。版本始终由网关宿主机解析，客户端只负责展示与触发，
 * 因此「安装最新版」不会因为手机端的网络环境而取到过期版本。
 */
class PluginBootstrap(private val rpc: DshRpc) {

    /**
     * 一次版本解析的结果。
     *
     * @param packageName 包名（不带版本）。
     * @param spec 安装用 spec：能确认版本时固定为 `name@version`，否则退化为不带版本号的包名（npm 解析 `latest`）。
     * @param version 注册表最新版本号，旧网关或探测失败时为空。
     * @param registry 回答这次查询的源仓库，安装时优先请求它。
     * @param description 包 manifest 的一句话描述。
     * @param alreadyInstalled 插件已在 profile 依赖里，只是没启用：此时应调用启用而不是重新安装。
     */
    data class ResolvedSpec(
        val packageName: String,
        val spec: String,
        val version: String? = null,
        val registry: String? = null,
        val description: String? = null,
        val alreadyInstalled: Boolean = false,
    )

    /** 已安装第三方插件在 npm 上的最新可升级版本。 */
    data class InstalledUpdate(
        val packageName: String,
        val installedVersion: String? = null,
        val latestVersion: String? = null,
        val registry: String? = null,
        val alreadyLatest: Boolean = false,
    )

    /**
     * 查询**已安装**插件在 npm 上的最新版本。
     *
     * `pluginManager/inspect` 对已安装的包会直接回 `already-installed`，所以更新入口改用
     * `pluginManager/listVersions`：由网关宿主机实时向 npm 查询比当前版本更新的版本列表。
     * 选择顺序：带 `latest` 标签的兼容版本 → 最新的非预发布兼容版本 → 最新的兼容版本；
     * 跳过非插件包和与当前 DSH 不兼容的版本。
     */
    suspend fun resolveInstalledLatest(packageName: String, timeoutMs: Long = 25_000): Result<InstalledUpdate> = runCatching {
        val name = packageName.trim()
        if (name.isBlank()) throw IllegalArgumentException("插件名称不能为空")
        val res = rpc.call("pluginManager/listVersions", buildJsonObject { put("name", name) }, timeoutMs = timeoutMs)
        when (val status = res.str("status")) {
            "listed" -> {
                val installed = res.str("installed")
                val versions = (res["versions"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
                val eligible = versions.filter { v ->
                    val bundle = (v["bundle"] as? JsonPrimitive)?.booleanOrNull ?: true
                    bundle && v["incompatible"] !is JsonObject
                }
                val taggedLatest = eligible.firstOrNull { v ->
                    (v["tags"] as? JsonArray).orEmpty().any { (it as? JsonPrimitive)?.content == "latest" }
                }
                val stable = eligible.firstOrNull { v ->
                    (v["prerelease"] as? JsonPrimitive)?.booleanOrNull != true
                }
                val latestEntry = taggedLatest ?: stable ?: eligible.firstOrNull()
                val latest = latestEntry?.str("version")
                InstalledUpdate(
                    packageName = name,
                    installedVersion = installed,
                    latestVersion = latest,
                    registry = res.str("registry"),
                    alreadyLatest = latest == null || latest == installed,
                )
            }
            "refused" -> throw IllegalStateException(updateRefusalHint(res.str("problem"), res.str("reason")))
            else -> throw IllegalStateException("无法检查插件更新（$status）")
        }
    }

    /** 把 `pluginManager/listVersions` 的 refusal 翻成一句可操作的中文提示。 */
    internal fun updateRefusalHint(problem: String?, reason: String?): String {
        val detail = reason?.trim()?.takeIf { it.isNotEmpty() }
        val hint = when (problem) {
            "not-updatable" -> "该插件不支持在 App 内更新（仅支持 npm 源安装的第三方插件）"
            "invalid-spec" -> "插件名称无效"
            "not-found" -> "在源仓库中未找到该插件包"
            "network" -> "网关访问包仓库网络失败"
            else -> "无法检查插件更新"
        }
        return if (detail.isNullOrBlank()) hint else "$hint：$detail"
    }

    /**
     * 查询插件的最新版本。
     *
     * 探测失败时不阻断安装：注册表网络异常、旧网关没有 `pluginManager/inspect` 等情况下
     * 返回不带版本号的 spec，安装阶段仍按 npm `latest` 语义取最新版。
     * 只有结构性问题（包名非法、不是 DSH 插件包）才以 [Result.failure] 结束，
     * 让用户立刻看到可读的原因而不是等待一次注定失败的下载。
     */
    suspend fun resolveLatest(packageName: String, timeoutMs: Long = 25_000): Result<ResolvedSpec> = runCatching {
        val name = packageName.trim()
        if (name.isBlank()) throw IllegalArgumentException("插件名称不能为空")
        val fallback = ResolvedSpec(packageName = name, spec = name)

        val inspection = runCatching {
            rpc.call("pluginManager/inspect", buildJsonObject { put("spec", name) }, timeoutMs = timeoutMs)
        }.getOrNull() ?: return@runCatching fallback

        when (inspection.str("status")) {
            "accepted" -> {
                if ((inspection["bundle"] as? JsonPrimitive)?.booleanOrNull == false) {
                    throw IllegalStateException("$name 不是 DSH 插件包（package.json 缺少 dsh.bundle）")
                }
                val version = inspection.str("version")?.takeIf { it.isNotBlank() }
                ResolvedSpec(
                    packageName = inspection.str("name")?.takeIf { it.isNotBlank() } ?: name,
                    spec = if (version != null) "$name@$version" else name,
                    version = version,
                    registry = inspection.str("registry")?.takeIf { it.isNotBlank() },
                    description = inspection.str("description")?.takeIf { it.isNotBlank() },
                )
            }

            "refused" -> when (val problem = inspection.str("problem")) {
                // 已安装只是未启用：让上层走 setBundleEnabled，省掉一次下载。
                "already-installed" -> fallback.copy(alreadyInstalled = true)
                "invalid-spec", "not-a-package", "not-a-bundle" ->
                    throw IllegalStateException(refusalHint(problem, inspection.str("reason")))
                // not-found / network / unknown 交给安装阶段的重试与镜像优选处理。
                else -> fallback
            }

            else -> fallback
        }
    }

    /** 把 `pluginManager/inspect` 的 refusal 翻成一句可操作的中文提示。 */
    internal fun refusalHint(problem: String?, reason: String?): String {
        val detail = reason?.trim()?.takeIf { it.isNotEmpty() }
        val hint = when (problem) {
            "invalid-spec" -> "插件包名称或安装地址格式无效"
            "not-found" -> "在源仓库中未找到该插件包"
            "not-a-package" -> "该地址不是有效的 npm 包"
            "not-a-bundle" -> "该包没有声明 DSH 插件（dsh.bundle）"
            "network" -> "网关访问包仓库网络失败"
            else -> "无法解析插件版本"
        }
        return if (detail.isNullOrBlank()) hint else "$hint：$detail"
    }

    private fun JsonObject.str(key: String): String? =
        (this[key] as? JsonPrimitive)?.let { runCatching { it.content }.getOrNull() }
            ?.takeIf { it.isNotBlank() && it != "null" }
}

/**
 * pnpm 的 `--registry` 只接受 http(s) URL。
 * DSH 的 `pluginManager/…` 用 JSON `null` 表示「交给 pnpm 自己的配置」，
 * 而 kotlinx 序列化会把 `null` 读成字符串 `"null"`，直接透传给网关会得到
 * `a registry must be an http(s) URL: null`。安装前统一在这里挡掉。
 */
internal fun isHttpRegistryUrl(value: String?): Boolean {
    val url = value?.trim().orEmpty()
    return Regex("^https?://\\S+$").matches(url)
}