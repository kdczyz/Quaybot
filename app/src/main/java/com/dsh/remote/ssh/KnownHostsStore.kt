package com.dsh.remote.ssh

import android.content.Context
import java.io.File

/**
 * SSH 主机密钥固定（TOFU：首次信任并持久化，之后密钥变化即拒绝连接）。
 *
 * JSch 在 `StrictHostKeyChecking=accept-new` 下会把首次见到的 host key 写入 known_hosts；
 * 已存在的主机若公钥变化，JSch 会抛 HostKeyException（错误信息由连接 UI 展示）。
 * 这里只负责给出稳定的私有 known_hosts 路径与重置能力。
 */
object KnownHostsStore {
    @Volatile private var appContext: Context? = null

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun ctx(): Context = appContext ?: throw IllegalStateException("KnownHostsStore not initialized")

    fun file(): File = File(ctx().filesDir, "ssh-known-hosts/known_hosts").apply {
        parentFile?.mkdirs()
        if (!exists()) runCatching { createNewFile() }
    }

    fun path(): String = file().absolutePath

    /** 已记录的主机条目（`host keytype base64`），供设置页展示。 */
    fun lines(): List<String> = runCatching {
        file().readLines().filter { it.isNotBlank() && !it.startsWith("#") }
    }.getOrDefault(emptyList())

    fun clear(): Boolean = runCatching { file().delete().let { true } }.getOrDefault(false)
}