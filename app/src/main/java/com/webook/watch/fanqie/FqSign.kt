package com.webook.watch.fanqie

import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * 番茄 App 端请求签名（纯算法，不依赖任何 native 库）。
 *
 * 头三件套：
 *   X-Khronos  = 当前 unix 秒
 *   X-Ladon    = 自定义 TEA 风格块密码，加密 "{khronos}-1611921764-3019"
 *   X-Helios   = 同一算法，用另一段随机数当 IV
 *   X-Argus    = protobuf(aid/device_id/query 的 SM3 前 6 字节…) → Simon 72 轮 → 混淆 → AES-128-CBC → base64
 *
 * 参数与常量来自对公开开源实现（hehecat/fq-api 等）的对照；每个算法都有
 * 已知测试向量钉死（见 FqSignTest / Sm3Test），向量与参考实现逐字节一致。
 * 上游若轮换盐值/密钥，这里需要跟着更新 —— 属于这类接口的固有维护成本。
 */
object FqSign {

    private const val AID = 1967
    private const val LADON_AID = 3019
    private const val LICENSE_ID = 1611921764L
    private const val SDK_VERSION_STR = "v04.04.05-ov-android"
    private const val SDK_VERSION = 134744640L

    private val SIGN_KEY = byteArrayOf(
        0xac.toByte(), 0x1a, 0xda.toByte(), 0xae.toByte(), 0x95.toByte(), 0xa7.toByte(), 0xaf.toByte(), 0x94.toByte(),
        0xa5.toByte(), 0x11, 0x4a, 0xb3.toByte(), 0xb3.toByte(), 0xa9.toByte(), 0x7d, 0xd8.toByte(),
        0x00, 0x50, 0xaa.toByte(), 0x0a, 0x39, 0x31, 0x4c, 0x40,
        0x52, 0x8c.toByte(), 0xae.toByte(), 0xc9.toByte(), 0x52, 0x56, 0xc2.toByte(), 0x8c.toByte()
    )
    private val INNER_SALT = byteArrayOf(0xf2.toByte(), 0x81.toByte(), 0x61, 0x6f)
    private const val SIMON_Z = 0x3DC94C3A046D678BL
    private val ARGUS_PREFIX = byteArrayOf(0xF2.toByte(), 0xF7.toByte(), 0xFC.toByte(), 0xFF.toByte(), 0xF2.toByte(), 0xF7.toByte(), 0xFC.toByte(), 0xFF.toByte())
    private val ARGUS_HEAD = byteArrayOf(0xA6.toByte(), 0x6E, 0xAD.toByte(), 0x9F.toByte(), 0x77, 0x01, 0xD0.toByte(), 0x0C, 0x18)

    // 预先算好的静态派生量（argus_static）
    private val simonRk: LongArray by lazy {
        val innerIn = ByteArray(68)
        System.arraycopy(SIGN_KEY, 0, innerIn, 0, 32)
        System.arraycopy(INNER_SALT, 0, innerIn, 32, 4)
        System.arraycopy(SIGN_KEY, 0, innerIn, 36, 32)
        val innerKey = Sm3.hash(innerIn)
        simonKeyExpansion(innerKey)
    }
    private val aesKey: ByteArray by lazy { md5(SIGN_KEY.copyOfRange(0, 16)) }
    private val aesIv: ByteArray by lazy { md5(SIGN_KEY.copyOfRange(16, 32)) }
    private val emptyBodyHash: ByteArray by lazy { Sm3.hash(ByteArray(16)).copyOfRange(0, 6) }

    private fun md5(b: ByteArray): ByteArray = MessageDigest.getInstance("MD5").digest(b)

    // ---------------- Ladon ----------------

    private fun rol64(x: Long, n: Int): Long {
        val k = n and 63
        return if (k == 0) x else (x shl k) or (x ushr (64 - k))
    }
    private fun ror64(x: Long, n: Int): Long {
        val k = n and 63
        return if (k == 0) x else (x ushr k) or (x shl (64 - k))
    }

    private fun buildLadonKeys(md5Hex: ByteArray): LongArray {
        val keys = LongArray(34)
        fun le(b: ByteArray, off: Int): Long {
            var v = 0L
            for (i in 7 downTo 0) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
            return v
        }
        var b0 = le(md5Hex, 0)
        var b8 = le(md5Hex, 8)
        val q = longArrayOf(le(md5Hex, 16), le(md5Hex, 24))
        keys[0] = b0
        for (i in 0 until 0x22) {
            val x9 = b0
            val x8 = (ror64(b8, 8) + x9) xor i.toLong()
            val nextB0 = x8 xor ror64(x9, 61)
            if (i + 1 < 34) keys[i + 1] = nextB0
            b0 = nextB0
            b8 = q[0]
            q[0] = q[1]
            q[1] = x8
        }
        return keys
    }

    fun encryptLadon(khronos: Long, random4: ByteArray): String {
        val keygen = random4 + "1967".toByteArray(Charsets.US_ASCII)
        val md5Raw = md5(keygen)
        val md5Hex = toHexLower(md5Raw).toByteArray(Charsets.US_ASCII)
        val keys = buildLadonKeys(md5Hex)

        val plainStr = "$khronos-$LICENSE_ID-$LADON_AID"
        val plain0 = plainStr.toByteArray(Charsets.US_ASCII)
        val pad = 16 - (plain0.size % 16)
        val plain = ByteArray(plain0.size + pad)
        System.arraycopy(plain0, 0, plain, 0, plain0.size)
        for (i in 0 until pad) plain[plain0.size + i] = pad.toByte()

        val out = ByteArray(4 + plain.size)
        System.arraycopy(random4, 0, out, 0, 4)
        var off = 4
        var p = 0
        while (p < plain.size) {
            var d0 = le64(plain, p)
            var d1 = le64(plain, p + 8)
            for (h in keys) {
                d1 = h xor (d0 + ror64(d1, 8))
                d0 = d1 xor ror64(d0, 0x3D)
            }
            putLe64(out, off, d0)
            putLe64(out, off + 8, d1)
            off += 16
            p += 16
        }
        return b64(out)
    }

    // ---------------- Simon ----------------

    private fun simonKeyExpansion(key32: ByteArray): LongArray {
        val key = LongArray(72)
        for (i in 0 until 4) key[i] = le64(key32, i * 8)
        for (i in 4 until 72) {
            var tmp = ror64(key[i - 1], 3) xor key[i - 3]
            tmp = tmp xor ror64(tmp, 1)
            val bit = ((SIMON_Z ushr ((i - 4) % 62)) and 1L)
            key[i] = (key[i - 4].inv()) xor tmp xor bit xor 3L
        }
        return key
    }

    private fun simonEncryptInPlace(buf: ByteArray, rk: LongArray) {
        var off = 0
        while (off < buf.size) {
            var x = le64(buf, off)
            var y = le64(buf, off + 8)
            for (k in rk) {
                val tmp = y
                y = x xor (rol64(y, 1) and rol64(y, 8)) xor rol64(y, 2) xor k
                x = tmp
            }
            putLe64(buf, off, x)
            putLe64(buf, off + 8, y)
            off += 16
        }
    }

    // ---------------- Argus ----------------

    private fun pushVarint(out: ByteArrayOutputStreamLite, v0: Long) {
        var v = v0 and 0xFFFFFFFFL
        while (v >= 0x80) {
            out.write(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
        out.write(v.toInt())
    }
    private fun pushPbVarint(out: ByteArrayOutputStreamLite, idx: Int, value: Long) {
        pushVarint(out, (idx shl 3).toLong())
        pushVarint(out, value)
    }
    private fun pushPbBytes(out: ByteArrayOutputStreamLite, idx: Int, data: ByteArray) {
        pushVarint(out, ((idx shl 3) or 2).toLong())
        pushVarint(out, data.size.toLong())
        out.write(data)
    }

    /** 暴露给测试的 protobuf 构造。 */
    fun buildArgusPb(
        query: String, timestamp: Long, deviceId: String,
        versionName: String, deviceType: String, osVersion: String, randVal: Int
    ): ByteArray {
        val qh = if (query.isEmpty()) emptyBodyHash else Sm3.hash(query.toByteArray(Charsets.UTF_8)).copyOfRange(0, 6)
        val pb = ByteArrayOutputStreamLite()
        pushPbVarint(pb, 1, (0x20200929L shl 1) and 0xFFFFFFFFL)
        pushPbVarint(pb, 2, 2)
        pushPbVarint(pb, 3, (randVal and 0x7FFFFFFF).toLong())
        pushPbBytes(pb, 4, "1967".toByteArray(Charsets.US_ASCII))
        pushPbBytes(pb, 5, deviceId.toByteArray(Charsets.US_ASCII))
        pushPbBytes(pb, 6, "1611921764".toByteArray(Charsets.US_ASCII))
        pushPbBytes(pb, 7, versionName.toByteArray(Charsets.US_ASCII))
        pushPbBytes(pb, 8, SDK_VERSION_STR.toByteArray(Charsets.US_ASCII))
        pushPbVarint(pb, 9, SDK_VERSION)
        pushPbBytes(pb, 10, ByteArray(8))
        pushPbVarint(pb, 11, 0)
        pushPbVarint(pb, 12, ((timestamp and 0xFFFFFFFFL) shl 1) and 0xFFFFFFFFL)
        pushPbBytes(pb, 13, emptyBodyHash)
        pushPbBytes(pb, 14, qh)
        pushPbVarint(pb, 20, 738)
        val sub = ByteArrayOutputStreamLite()
        pushPbBytes(sub, 1, deviceType.toByteArray(Charsets.US_ASCII))
        pushPbBytes(sub, 2, osVersion.toByteArray(Charsets.US_ASCII))
        pushPbBytes(sub, 3, "googleplay".toByteArray(Charsets.US_ASCII))
        pushPbVarint(sub, 4, 0x48000000L)
        pushPbBytes(pb, 23, sub.toByteArray())
        return pb.toByteArray()
    }

    fun encryptArgus(
        query: String, timestamp: Long, deviceId: String,
        versionName: String, deviceType: String, osVersion: String, randVal: Int
    ): String {
        var pb = buildArgusPb(query, timestamp, deviceId, versionName, deviceType, osVersion, randVal)
        val pad = 16 - (pb.size % 16)
        pb = pb + ByteArray(pad) { pad.toByte() }
        simonEncryptInPlace(pb, simonRk)

        val innerLen = 8 + pb.size
        val buf = ByteArray(ARGUS_HEAD.size + innerLen + 2)
        System.arraycopy(ARGUS_HEAD, 0, buf, 0, ARGUS_HEAD.size)
        System.arraycopy(ARGUS_PREFIX, 0, buf, ARGUS_HEAD.size, 8)
        System.arraycopy(pb, 0, buf, 17, pb.size)
        // XOR：只作用于 pb 部分（offset 17 起，到 17+pb.size 为止）——
        // 末尾给 "ao" 留的两个字节此刻还是 0，不能被卷进 XOR（参考实现在 XOR 之后才 append "ao"）
        val xorEnd = 17 + pb.size
        for (i in 17 until xorEnd) {
            buf[i] = (buf[i].toInt() xor ARGUS_PREFIX[(i - 17) % 8].toInt()).toByte()
        }
        // 反转 [9, 9+innerLen)
        var l = 9
        var r = 9 + innerLen - 1
        while (l < r) {
            val t = buf[l]; buf[l] = buf[r]; buf[r] = t; l++; r--
        }
        // 末尾 "ao"
        buf[buf.size - 2] = 'a'.code.toByte()
        buf[buf.size - 1] = 'o'.code.toByte()

        // ⚠️ 不要自己预先 pad：Java 的 "AES/CBC/PKCS5Padding" 已经做了 PKCS7 填充
        // （对齐时补一整块 16），与 Rust 的 encrypt_padded_b2b_mut::<Pkcs7> 行为一致。
        // 早先预 pad 一次、cipher 再 pad 一次 → 多出 16 字节，测试向量对不上。
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(aesKey, "AES"), IvParameterSpec(aesIv))
        val ct = cipher.doFinal(buf)
        val out = ByteArray(2 + ct.size)
        out[0] = 0xF2.toByte(); out[1] = 0x81.toByte()
        System.arraycopy(ct, 0, out, 2, ct.size)
        return b64(out)
    }

    // ---------------- 小工具 ----------------

    private fun le64(b: ByteArray, off: Int): Long {
        var v = 0L
        for (i in 7 downTo 0) v = (v shl 8) or (b[off + i].toLong() and 0xFF)
        return v
    }
    private fun putLe64(b: ByteArray, off: Int, v: Long) {
        for (i in 0 until 8) b[off + i] = ((v ushr (8 * i)) and 0xFF).toByte()
    }
    fun toHexLower(b: ByteArray): String {
        val sb = StringBuilder(b.size * 2)
        for (x in b) sb.append(String.format("%02x", x.toInt() and 0xFF))
        return sb.toString()
    }
    /**
     * 纯 Kotlin base64（标准表、无换行）。
     * 不用 android.util.Base64：签名是纯算法，要能在 JVM 单测里直接跑测试向量。
     */
    private const val B64_TABLE = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
    private fun b64(b: ByteArray): String {
        val sb = StringBuilder((b.size + 2) / 3 * 4)
        var i = 0
        while (i < b.size) {
            val b0 = b[i].toInt() and 0xFF
            val b1 = if (i + 1 < b.size) b[i + 1].toInt() and 0xFF else 0
            val b2 = if (i + 2 < b.size) b[i + 2].toInt() and 0xFF else 0
            sb.append(B64_TABLE[b0 ushr 2])
            sb.append(B64_TABLE[((b0 and 3) shl 4) or (b1 ushr 4)])
            sb.append(if (i + 1 < b.size) B64_TABLE[((b1 and 0xF) shl 2) or (b2 ushr 6)] else '=')
            sb.append(if (i + 2 < b.size) B64_TABLE[b2 and 0x3F] else '=')
            i += 3
        }
        return sb.toString()
    }

    /** 极简 ByteArray 输出流，避免依赖 java.io.ByteArrayOutputStream 的同步开销（可忽略，但顺手）。 */
    class ByteArrayOutputStreamLite {
        private var buf = ByteArray(256)
        private var len = 0
        fun write(b: Int) {
            if (len == buf.size) buf = buf.copyOf(buf.size * 2)
            buf[len++] = b.toByte()
        }
        fun write(b: ByteArray) {
            if (len + b.size > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, len + b.size))
            System.arraycopy(b, 0, buf, len, b.size); len += b.size
        }
        fun toByteArray(): ByteArray = buf.copyOf(len)
    }
}
