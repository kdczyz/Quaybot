package com.dsh.remote.store

import android.content.Context
import android.util.Log
import androidx.security.crypto.EncryptedFile
import androidx.security.crypto.MasterKey
import com.dsh.remote.gateway.GatewayRegistry
import java.io.File

/**
 * 网关注册表的加密持久化（EncryptedFile + Android Keystore 主密钥）。
 *
 * 教训（实测踩坑）：load() 失败静默返回空表 → 内存空 registry 后续任何 upsert
 * 都会把旧文件覆盖成只有一条的表 → 数据"蒸发"。所以：
 * - load 失败要打日志并保留坏文件副本（可人工恢复），绝不让空表直接覆盖好文件；
 * - save 前检查：新表为空但已有文件非空 → 拒绝覆盖（保护数据）。
 */
class SecureGatewayStore(private val context: Context) {

    private val storeDir: File by lazy {
        File(context.filesDir, "gateway-store").apply { mkdirs() }
    }

    private val masterKey: MasterKey by lazy {
        MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
    }

    private val storeFile: File get() = File(storeDir, "registry.bin")

    private fun encrypted(file: File): EncryptedFile = EncryptedFile.Builder(
        context, file, masterKey, EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB
    ).build()

    @Volatile var lastError: String? = null
        private set

    @Synchronized
    fun load(): GatewayRegistry {
        val f = storeFile
        if (!f.exists()) return GatewayRegistry()
        return runCatching {
            encrypted(f).openFileInput().use { input ->
                input.readBytes().decodeToString().let(GatewayRegistry::decode)
            }
        }.onFailure {
            lastError = "${it.javaClass.simpleName}: ${it.message}"
            Log.e(TAG, "registry load failed; keeping corrupt file for inspection", it)
            // 保留坏文件副本，避免下次 save 覆盖丢失
            runCatching {
                val bad = File(storeDir, "registry.bin.bad")
                f.copyTo(bad, overwrite = true)
            }
        }.getOrElse {
            GatewayRegistry()
        }
    }

    @Synchronized
    fun save(registry: GatewayRegistry) {
        // 防蒸发：内存空表 + 磁盘已有文件 → 大概率是 load 失败后的误覆盖
        if (registry.entries.isEmpty() && storeFile.exists() && storeFile.length() > 0) {
            Log.w(TAG, "refusing to overwrite non-empty store with empty registry")
            return
        }
        // 注意：EncryptedFile 把文件名绑进 AEAD 关联数据（AAD = File.getName()）。
        // 先写 tmp 再 rename 会导致 AAD 变化 → 读回必然失败（"No matching key found"）。
        // 所以必须直接对目标文件写；而 openFileOutput 要求目标不存在 → 先删旧文件。
        val keep = if (storeFile.exists()) storeFile.renameTo(File(storeDir, "registry.bin.bak")) else false
        runCatching {
            encrypted(storeFile).openFileOutput().use { it.write(registry.encode().encodeToByteArray()) }
            if (keep) File(storeDir, "registry.bin.bak").delete()
            lastError = null
        }.onFailure {
            Log.e(TAG, "registry save failed", it)
            lastError = "save: ${it.javaClass.simpleName}: ${it.message}"
            storeFile.delete()
            if (keep) File(storeDir, "registry.bin.bak").renameTo(storeFile)
        }
    }

    private companion object { const val TAG = "SecureGatewayStore" }
}
