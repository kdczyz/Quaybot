package com.dsh.remote.net

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * DSH Remote 端到端加密原语（与网关 `modules/remote/src/crypto.mjs` 逐字节兼容）。
 *
 * 协议栈：ECDH P-256 (secp256r1) + HKDF-SHA256 + AES-256-GCM + 每隧道 tunnelId 域分离。
 * - 支持 v2 隧道强隔离（tunnelId 强制绑定进 Bind Proof、HKDF info、以及每帧 AES-GCM AAD）；
 * - 支持零知识口令认证（PBKDF2-HMAC-SHA256 本地派生 32B 密钥后发 HMAC 证明，明文密码永不上网）；
 * - 零外部密码库依赖，纯标准 JCA，兼容 Android 与 JVM 单测。
 */
object E2eCrypto {
    const val PROTO_VERSION_V1 = 1
    const val PROTO_VERSION_V2 = 2
    const val FRAME_VERSION: Byte = 1
    const val FRAME_DATA: Byte = 1
    const val FRAME_CONTROL: Byte = 2
    const val FRAME_CLOSE: Byte = 3
    const val KEY_LEN = 32
    const val SID_LEN = 16
    const val HEADER_LEN = 6
    const val TAG_LEN = 16
    const val DEFAULT_PW_KDF_ITERATIONS = 100_000

    private const val BIND_CONTEXT_V1 = "dsh-remote/v1/bind"
    private const val BIND_CONTEXT_V2 = "dsh-remote/v2/bind"
    private const val BIND_CONTEXT_V2_PW = "dsh-remote/v2/bind-pw"
    private const val BIND_CONTEXT_V2_ACCOUNT = "dsh-remote/v2/bind-account"
    private const val KEY_INFO_V1 = "dsh-remote/v1/keys"
    private const val KEY_INFO_V2 = "dsh-remote/v2/keys"

    /** 线程局部复用的 AES-GCM Cipher，避免大文件传输时每 64KB 帧重复触发 JCA Provider 查找。 */
    private val aesGcmCipherLocal = object : ThreadLocal<Cipher>() {
        override fun initialValue(): Cipher = Cipher.getInstance("AES/GCM/NoPadding")
    }

    fun b64u(bytes: ByteArray): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

    fun unb64u(text: String): ByteArray {
        val normalized = text.trim().replace('-', '+').replace('_', '/')
        val pad = (4 - (normalized.length % 4)) % 4
        val padded = normalized + "=".repeat(pad)
        return Base64.getDecoder().decode(padded)
    }

    fun generateEcKeyPair(): KeyPair {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        return kpg.generateKeyPair()
    }

    fun spkiB64u(keyPair: KeyPair): String = b64u(keyPair.public.encoded)

    fun sharedSecret(privateKey: PrivateKey, serverSpkiB64: String): ByteArray {
        val pubSpec = X509EncodedKeySpec(unb64u(serverSpkiB64))
        val serverPub = KeyFactory.getInstance("EC").generatePublic(pubSpec)
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(privateKey)
        ka.doPhase(serverPub, true)
        return ka.generateSecret()
    }

    fun passwordKdfSalt(tunnelId: String): String = "dsh-e2e-pw:$tunnelId"

    fun derivePasswordKey(
        password: String,
        tunnelId: String,
        iterations: Int = DEFAULT_PW_KDF_ITERATIONS,
        saltOverride: String? = null,
    ): ByteArray {
        require(password.isNotEmpty()) { "password must not be empty" }
        require(tunnelId.isNotEmpty()) { "tunnelId must not be empty" }
        val salt = (saltOverride ?: passwordKdfSalt(tunnelId)).toByteArray(Charsets.UTF_8)
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_LEN * 8)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
    }

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    fun bindProof(
        secretKey: ByteArray,
        kid: String,
        spk: String,
        cpk: String,
        nonceB64: String,
        tunnelId: String? = null,
        auth: String = "psk",
    ): ByteArray {
        val out = ByteArrayOutputStream()
        val zero = byteArrayOf(0)
        if (!tunnelId.isNullOrEmpty()) {
            val ctx = when (auth) {
                "password" -> BIND_CONTEXT_V2_PW
                "account" -> BIND_CONTEXT_V2_ACCOUNT
                else -> BIND_CONTEXT_V2
            }
            out.write(ctx.toByteArray(Charsets.UTF_8))
            out.write(zero)
            out.write(tunnelId.toByteArray(Charsets.UTF_8))
            out.write(zero)
        } else {
            out.write(BIND_CONTEXT_V1.toByteArray(Charsets.UTF_8))
            out.write(zero)
        }
        out.write(kid.toByteArray(Charsets.UTF_8))
        out.write(zero)
        out.write(spk.toByteArray(Charsets.UTF_8))
        out.write(zero)
        out.write(cpk.toByteArray(Charsets.UTF_8))
        out.write(zero)
        out.write(unb64u(nonceB64))
        return hmacSha256(secretKey, out.toByteArray())
    }

    /** RFC 5869 HKDF-SHA256 (Extract + Expand). */
    fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
        val effectiveSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prk = hmacSha256(effectiveSalt, ikm)
        val out = ByteArray(length)
        var t = ByteArray(0)
        var pos = 0
        var counter = 1
        while (pos < length) {
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(prk, "HmacSHA256"))
            mac.update(t)
            mac.update(info)
            mac.update(counter.toByte())
            t = mac.doFinal()
            val copy = minOf(t.size, length - pos)
            System.arraycopy(t, 0, out, pos, copy)
            pos += copy
            counter++
        }
        return out
    }

    data class DerivedKeys(val c2s: ByteArray, val s2c: ByteArray)

    fun deriveKeys(
        secret: ByteArray,
        salt: ByteArray,
        kid: String,
        spk: String,
        cpk: String,
        sessionId: ByteArray,
        tunnelId: String? = null,
    ): DerivedKeys {
        val info = ByteArrayOutputStream()
        if (!tunnelId.isNullOrEmpty()) {
            info.write(KEY_INFO_V2.toByteArray(Charsets.UTF_8))
            info.write(0)
            info.write(tunnelId.toByteArray(Charsets.UTF_8))
            info.write(0)
        } else {
            info.write(KEY_INFO_V1.toByteArray(Charsets.UTF_8))
            info.write(0)
        }
        info.write(kid.toByteArray(Charsets.UTF_8))
        info.write(unb64u(spk))
        info.write(unb64u(cpk))
        info.write(sessionId)
        val okm = hkdfSha256(secret, salt, info.toByteArray(), KEY_LEN * 2)
        return DerivedKeys(
            c2s = okm.copyOfRange(0, KEY_LEN),
            s2c = okm.copyOfRange(KEY_LEN, KEY_LEN * 2),
        )
    }

    fun frameAadExtra(direction: String, tunnelId: String? = null): ByteArray {
        if (!tunnelId.isNullOrEmpty()) {
            return "$tunnelId\u0000$direction".toByteArray(Charsets.UTF_8)
        }
        return direction.toByteArray(Charsets.UTF_8)
    }

    private fun nonceFor(seq: Long): ByteArray {
        require(seq in 0L..0xffffffffL) { "invalid seq: $seq" }
        val buf = ByteBuffer.allocate(12).order(ByteOrder.BIG_ENDIAN)
        buf.putInt(0)
        buf.putLong(seq)
        return buf.array()
    }

    fun sealFrame(
        key: ByteArray,
        sid: ByteArray,
        seq: Long,
        type: Byte = FRAME_DATA,
        plaintext: ByteArray,
        aadExtra: ByteArray? = null,
        keySpec: SecretKeySpec? = null,
    ): ByteArray {
        require(seq in 0L..0xffffffffL) { "invalid seq: $seq" }
        val header = ByteArray(HEADER_LEN)
        header[0] = FRAME_VERSION
        header[1] = type
        header[2] = ((seq ushr 24) and 0xff).toByte()
        header[3] = ((seq ushr 16) and 0xff).toByte()
        header[4] = ((seq ushr 8) and 0xff).toByte()
        header[5] = (seq and 0xff).toByte()
        val aad = buildAad(header, sid, aadExtra)
        val cipher = aesGcmCipherLocal.get() ?: Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keySpec ?: SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonceFor(seq)))
        cipher.updateAAD(aad)
        val encrypted = cipher.doFinal(plaintext) // ciphertext || 16B tag
        val out = ByteArray(HEADER_LEN + encrypted.size)
        System.arraycopy(header, 0, out, 0, HEADER_LEN)
        System.arraycopy(encrypted, 0, out, HEADER_LEN, encrypted.size)
        return out
    }

    data class OpenedFrame(val seq: Long, val type: Byte, val plaintext: ByteArray)

    fun openFrame(
        key: ByteArray,
        sid: ByteArray,
        frame: ByteArray,
        aadExtra: ByteArray? = null,
        keySpec: SecretKeySpec? = null,
    ): OpenedFrame {
        if (frame.size < HEADER_LEN + TAG_LEN) throw IllegalArgumentException("frame too short: ${frame.size}")
        if (frame[0] != FRAME_VERSION) throw IllegalArgumentException("unsupported frame version: ${frame[0]}")
        val type = frame[1]
        val seq = ((frame[2].toLong() and 0xff) shl 24) or
            ((frame[3].toLong() and 0xff) shl 16) or
            ((frame[4].toLong() and 0xff) shl 8) or
            (frame[5].toLong() and 0xff)
        val aad = buildAadFromFrameHeader(frame, sid, aadExtra)
        val cipher = aesGcmCipherLocal.get() ?: Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, keySpec ?: SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonceFor(seq)))
        cipher.updateAAD(aad)
        val plaintext = cipher.doFinal(frame, HEADER_LEN, frame.size - HEADER_LEN)
        return OpenedFrame(seq = seq, type = type, plaintext = plaintext)
    }

    private fun buildAadFromFrameHeader(frame: ByteArray, sid: ByteArray, aadExtra: ByteArray?): ByteArray {
        val extraLen = aadExtra?.size ?: 0
        val out = ByteArray(HEADER_LEN + sid.size + extraLen)
        System.arraycopy(frame, 0, out, 0, HEADER_LEN)
        System.arraycopy(sid, 0, out, HEADER_LEN, sid.size)
        if (aadExtra != null && extraLen > 0) {
            System.arraycopy(aadExtra, 0, out, HEADER_LEN + sid.size, extraLen)
        }
        return out
    }

    private fun buildAad(header: ByteArray, sid: ByteArray, aadExtra: ByteArray?): ByteArray {
        val extraLen = aadExtra?.size ?: 0
        val out = ByteArray(header.size + sid.size + extraLen)
        System.arraycopy(header, 0, out, 0, header.size)
        System.arraycopy(sid, 0, out, header.size, sid.size)
        if (aadExtra != null && extraLen > 0) {
            System.arraycopy(aadExtra, 0, out, header.size + sid.size, extraLen)
        }
        return out
    }

    fun encodeLengthPrefixed(frame: ByteArray): ByteArray {
        val out = ByteArray(4 + frame.size)
        ByteBuffer.wrap(out, 0, 4).order(ByteOrder.BIG_ENDIAN).putInt(frame.size)
        System.arraycopy(frame, 0, out, 4, frame.size)
        return out
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    /** SHA-256（账号票据派生 bindKey 用）。 */
    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    class FrameDecoder(private val maxFrameBytes: Int = 64 * 1024 * 1024) {
        private var buf = ByteArray(0)

        fun push(chunk: ByteArray): List<ByteArray> {
            if (chunk.isNotEmpty()) {
                val merged = ByteArray(buf.size + chunk.size)
                System.arraycopy(buf, 0, merged, 0, buf.size)
                System.arraycopy(chunk, 0, merged, buf.size, chunk.size)
                buf = merged
            }
            val frames = ArrayList<ByteArray>()
            var offset = 0
            while (buf.size - offset >= 4) {
                val len = ByteBuffer.wrap(buf, offset, 4).order(ByteOrder.BIG_ENDIAN).int
                if (len < 0 || len > maxFrameBytes) {
                    throw IllegalArgumentException("frame too large: $len")
                }
                if (buf.size - offset < 4 + len) break
                frames.add(buf.copyOfRange(offset + 4, offset + 4 + len))
                offset += 4 + len
            }
            if (offset > 0) {
                buf = if (offset == buf.size) ByteArray(0) else buf.copyOfRange(offset, buf.size)
            }
            return frames
        }
    }

    class ReplayWindow(private val size: Int = 1024) {
        private var top: Long = -1L
        private val bits = BooleanArray(size)

        @Synchronized
        fun allows(seq: Long): Boolean {
            if (seq < 0L) return false
            if (top < 0L || seq > top) return true
            val idx = (top - seq).toInt()
            if (idx >= size) return false
            return !bits[idx]
        }

        @Synchronized
        fun accept(seq: Long): Boolean {
            if (seq < 0L) return false
            if (top < 0L) {
                top = seq
                bits.fill(false)
                bits[0] = true
                return true
            }
            if (seq > top) {
                val shift = (seq - top).toInt()
                if (shift >= size || shift < 0) {
                    bits.fill(false)
                } else {
                    System.arraycopy(bits, 0, bits, shift, size - shift)
                    bits.fill(false, 0, shift)
                }
                top = seq
                bits[0] = true
                return true
            }
            val idx = (top - seq).toInt()
            if (idx >= size) return false
            if (bits[idx]) return false
            bits[idx] = true
            return true
        }
    }
}
