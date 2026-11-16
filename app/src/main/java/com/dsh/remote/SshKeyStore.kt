package com.dsh.remote

import android.content.Context
import java.io.File

/** SSH 私钥导入的存储位置（私有目录，不参与备份）。 */
object SshKeyStore {
    @Volatile private var appContext: Context? = null

    fun init(context: Context) { appContext = context.applicationContext }

    fun keysDir(): String {
        val ctx = appContext ?: throw IllegalStateException("SshKeyStore not initialized")
        return File(ctx.filesDir, "ssh-keys").apply { mkdirs() }.absolutePath
    }

    fun importKey(name: String, pem: String): File {
        val f = File(keysDir(), name)
        f.writeText(pem)
        f.setReadable(false, false); f.setReadable(true, true)
        f.setWritable(false, false); f.setWritable(true, true)
        f.setExecutable(false, false)
        return f
    }

    fun listKeys(): List<File> = File(keysDir()).listFiles()?.filter { it.isFile }.orEmpty()

    fun deleteKey(name: String): Boolean = File(keysDir(), name).delete()
}
