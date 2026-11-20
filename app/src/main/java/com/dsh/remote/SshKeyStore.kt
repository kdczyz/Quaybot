package com.dsh.remote

import android.content.Context
import androidx.security.crypto.EncryptedFile
import androidx.security.crypto.MasterKey
import java.io.File

/**
 * SSH 私钥的加密存储（Android Keystore 主密钥 + EncryptedFile，AES256-GCM-HKDF）。
 *
 * 历史版本把 PEM 明文写在 `files/ssh-keys/` 下，只靠目录权限保护；现在：
 * - 导入即加密落盘；
 * - 读取时若发现旧版明文（以 `-----BEGIN` / `PuTTY-User-Key-File` 开头）自动迁移为加密；
 * - JSch 只接受文件路径，因此连接期间解密到私有缓存目录的同名临时文件，认证结束立即删除。
 */
object SshKeyStore {
    @Volatile private var appContext: Context? = null
    @Volatile private var cachedMasterKey: MasterKey? = null

    private const val KEYS_DIR = "ssh-keys"
    private const val TMP_DIR = "ssh-key-tmp"

    fun init(context: Context) {
        appContext = context.applicationContext
    }

    private fun ctx(): Context = appContext ?: throw IllegalStateException("SshKeyStore not initialized")

    fun keysDir(): String = File(ctx().filesDir, KEYS_DIR).apply { mkdirs() }.absolutePath

    private fun masterKey(): MasterKey = cachedMasterKey ?: MasterKey.Builder(ctx())
        .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
        .build()
        .also { cachedMasterKey = it }

    private fun encrypted(file: File): EncryptedFile = EncryptedFile.Builder(
        ctx(), file, masterKey(), EncryptedFile.FileEncryptionScheme.AES256_GCM_HKDF_4KB
    ).build()

    private fun sanitizeName(name: String): String {
        val clean = name.trim().substringAfterLast('/').substringAfterLast('\\')
        require(clean.isNotEmpty() && clean == name.trim() && !clean.startsWith(".")) {
            "非法的密钥名称: $name"
        }
        return clean
    }

    private fun writeEncrypted(target: File, content: String) {
        // EncryptedFile.openFileOutput 要求目标不存在；先删旧文件再写，避免 AEAD 关联数据错位。
        if (target.exists()) target.delete()
        encrypted(target).openFileOutput().use { it.write(content.encodeToByteArray()) }
        target.setReadable(false, false)
        target.setReadable(true, true)
        target.setWritable(false, false)
        target.setWritable(true, true)
        target.setExecutable(false, false)
    }

    fun importKey(name: String, pem: String): File {
        val clean = sanitizeName(name)
        val f = File(keysDir(), clean)
        writeEncrypted(f, pem)
        return f
    }

    /** 解密读取私钥文本；旧版明文文件会被就地迁移为加密存储。 */
    fun readKey(name: String): String? {
        val clean = runCatching { sanitizeName(name) }.getOrNull() ?: return null
        val f = File(keysDir(), clean)
        if (!f.exists() || !f.isFile) return null
        val decrypted = runCatching {
            encrypted(f).openFileInput().use { it.readBytes().decodeToString() }
        }.getOrNull()
        if (decrypted != null) return decrypted

        // 旧版明文兼容：确认内容像私钥再迁移，避免把损坏的密文误当明文写回。
        val legacy = runCatching { f.readText() }.getOrNull() ?: return null
        val looksLikeKey = legacy.contains("-----BEGIN") || legacy.contains("PuTTY-User-Key-File")
        if (!looksLikeKey) return null
        runCatching { writeEncrypted(f, legacy) }
        return legacy
    }

    fun listKeys(): List<File> = File(keysDir()).listFiles()?.filter { it.isFile }.orEmpty()

    fun deleteKey(name: String): Boolean {
        val clean = runCatching { sanitizeName(name) }.getOrNull() ?: return false
        return File(keysDir(), clean).delete()
    }

    /**
     * 解密到私有缓存目录的同名临时文件，供 JSch `addIdentity(path)` 使用。
     * 调用方必须在认证结束后删除（见 [SshSession.connect] 的 finally）。
     */
    fun materialize(name: String): File? {
        val content = readKey(name) ?: return null
        val clean = runCatching { sanitizeName(name) }.getOrNull() ?: return null
        val dir = File(ctx().cacheDir, TMP_DIR).apply { mkdirs() }
        val out = File(dir, clean)
        out.writeText(content)
        out.setReadable(false, false)
        out.setReadable(true, true)
        out.setWritable(false, false)
        out.setWritable(true, true)
        out.setExecutable(false, false)
        return out
    }

    fun cleanupTemps() {
        runCatching { File(ctx().cacheDir, TMP_DIR).listFiles()?.forEach { it.delete() } }
    }
}