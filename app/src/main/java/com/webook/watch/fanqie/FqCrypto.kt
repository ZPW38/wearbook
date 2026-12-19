package com.webook.watch.fanqie

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 番茄接口用到的加密小工具（纯 JVM，无 Android 依赖，可单测）。
 *
 * - registerkey：请求加密 / 响应解密（主密钥 AES-128-CBC）
 * - 章节正文：secret_key（注册时换到的 16 字节）AES-128-CBC → 可能 gzip
 * - gzip 压缩（registerkey 请求体）
 */
object FqCrypto {

    /** registerkey 的主密钥：既用来加密请求内容，也用来解密响应里的 key（两者是同一把）。 */
    private val MASTER = hex("ac25c67ddd8f38c1b37a2348828e222e")
    private val REQ_KEY = MASTER

    private val rng = SecureRandom()

    fun hex(s: String): ByteArray {
        require(s.length % 2 == 0)
        return ByteArray(s.length / 2) { ((s[it * 2].digitToInt(16) shl 4) or s[it * 2 + 1].digitToInt(16)).toByte() }
    }

    private fun reqKey(): ByteArray = REQ_KEY

    private fun aesCbcDecrypt(ct: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return c.doFinal(ct)
    }

    private fun aesCbcEncrypt(data: ByteArray, key: ByteArray, iv: ByteArray): ByteArray {
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), IvParameterSpec(iv))
        return c.doFinal(data)
    }

    /**
     * 生成 registerkey 请求的 content：
     * `base64( iv(16) || AES-128-CBC(reqKey, iv, pkcs7(hex(reverseHex(device_id)))) )`
     */
    fun encryptRegisterKeyRequest(deviceId: String): String {
        val hexStr = reverseHex(deviceId)
        val raw = hex(hexStr)
        val iv = ByteArray(16).also { rng.nextBytes(it) }
        val enc = aesCbcEncrypt(raw, reqKey(), iv)
        return b64(iv + enc)
    }

    /**
     * 32 个 hex 字符按「每 2 个字节一组倒序」重排。
     * 例：device_id 的 hex 是 "0011223344556677..." → 输出反过来的字节对。
     */
    fun reverseHex(deviceId: String): String {
        val n = deviceId.toLongOrNull() ?: throw IllegalArgumentException("device_id 不是数字")
        val h = String.format("%032x", n)
        val sb = StringBuilder(32)
        var i = 32
        while (i >= 2) {
            sb.append(h, i - 2, i)
            i -= 2
        }
        return sb.toString()
    }

    /** 解密 registerkey 响应的 `data.key`，得到 16 字节 secret_key（hex 字符串）。 */
    fun decryptRegisterKey(keyB64: String): String {
        val data = unB64(keyB64)
        val iv = data.copyOfRange(0, 16)
        val ct = data.copyOfRange(16, data.size)
        val pt = aesCbcDecrypt(ct, MASTER, iv)
        return FqSign.toHexLower(pt)
    }

    /** 解密章节 content：base64 → iv(16)+ct → AES → 可能 gzip。 */
    fun decryptContent(contentB64: String, secretKeyHex: String): ByteArray {
        val raw = unB64(contentB64)
        val iv = raw.copyOfRange(0, 16)
        val ct = raw.copyOfRange(16, raw.size)
        val pt = aesCbcDecrypt(ct, hex(secretKeyHex), iv)
        if (pt.size >= 2 && pt[0] == 0x1f.toByte() && pt[1] == 0x8b.toByte()) {
            GZIPInputStream(pt.inputStream()).use { return it.readBytes() }
        }
        return pt
    }

    fun gzip(data: ByteArray): ByteArray {
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(data) }
        return bos.toByteArray()
    }

    fun md5Hex(s: String): String = FqSign.toHexLower(MessageDigest.getInstance("MD5").digest(s.toByteArray()))

    // ---- 纯 Kotlin base64（与 FqSign 同一套，避免 android.util.Base64 依赖） ----
    private const val B64 = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    fun b64(b: ByteArray): String {
        val sb = StringBuilder((b.size + 2) / 3 * 4)
        var i = 0
        while (i < b.size) {
            val b0 = b[i].toInt() and 0xFF
            val b1 = if (i + 1 < b.size) b[i + 1].toInt() and 0xFF else 0
            val b2 = if (i + 2 < b.size) b[i + 2].toInt() and 0xFF else 0
            sb.append(B64[b0 ushr 2])
            sb.append(B64[((b0 and 3) shl 4) or (b1 ushr 4)])
            sb.append(if (i + 1 < b.size) B64[((b1 and 0xF) shl 2) or (b2 ushr 6)] else '=')
            sb.append(if (i + 2 < b.size) B64[b2 and 0x3F] else '=')
            i += 3
        }
        return sb.toString()
    }
    fun unB64(s: String): ByteArray {
        val clean = s.trim().replace("\n", "").replace("\r", "").replace('+', '+')
        val out = ByteArrayOutputStream()
        var i = 0
        val lookup = IntArray(128) { -1 }
        for (k in B64.indices) lookup[B64[k].code] = k
        while (i + 3 < clean.length) {
            val c0 = clean[i]; val c1 = clean[i + 1]; val c2 = clean[i + 2]; val c3 = clean[i + 3]
            val v0 = lookup[c0.code]; val v1 = lookup[c1.code]
            val v2 = if (c2 == '=') 0 else lookup[c2.code]
            val v3 = if (c3 == '=') 0 else lookup[c3.code]
            out.write((v0 shl 2) or (v1 ushr 4))
            if (c2 != '=') out.write(((v1 and 0xF) shl 4) or (v2 ushr 2))
            if (c3 != '=') out.write(((v2 and 3) shl 6) or v3)
            i += 4
        }
        return out.toByteArray()
    }
}
