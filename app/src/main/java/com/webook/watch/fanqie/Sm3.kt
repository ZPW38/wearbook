package com.webook.watch.fanqie

/**
 * SM3 国密哈希，纯 Kotlin 实现（不引第三方库）。
 *
 * 番茄的 App 端签名 (X-Argus) 要对 query 做 SM3 取前 6 字节，所以这里必须有它。
 * 实现按 GB/T 32905-2016：消息分块 512bit → 迭代压缩 64 轮 → 输出 256bit。
 *
 * 正确性由 `Sm3Test` 用空串/abc 两个标准向量钉死；另外整条签名链路
 * 与开源参考实现的 Rust 测试向量做过逐字节比对。
 */
object Sm3 {

    private val IV = intArrayOf(
        0x7380166f.toInt(), 0x4914b2b9.toInt(), 0x172442d7.toInt(), 0xda8a0600.toInt(),
        0xa96f30bc.toInt(), 0x163138aa.toInt(), 0xe38dee4d.toInt(), 0xb0fb0e4e.toInt()
    )

    private fun rotl(x: Int, n: Int): Int = (x shl n) or (x ushr (32 - n))

    private fun p0(x: Int): Int = x xor rotl(x, 9) xor rotl(x, 17)
    private fun p1(x: Int): Int = x xor rotl(x, 15) xor rotl(x, 23)

    private fun ff(a: Int, b: Int, c: Int, j: Int): Int =
        if (j < 16) a xor b xor c else (a and b) or (a and c) or (b and c)

    private fun gg(a: Int, b: Int, c: Int, j: Int): Int =
        if (j < 16) a xor b xor c else (a and b) or (a.inv() and c)

    fun hash(data: ByteArray): ByteArray {
        // padding：0x80，补 0 到 56 mod 64，末尾 8 字节大端 bit 长度
        val bitLen = data.size.toLong() * 8
        val padLen = ((data.size + 9 + 63) / 64) * 64
        val m = ByteArray(padLen)
        System.arraycopy(data, 0, m, 0, data.size)
        m[data.size] = 0x80.toByte()
        for (i in 0 until 8) {
            m[padLen - 1 - i] = ((bitLen ushr (8 * i)) and 0xFF).toByte()
        }

        val v = IV.copyOf()
        val w = IntArray(68)
        val w1 = IntArray(64)
        var off = 0
        while (off < padLen) {
            for (i in 0 until 16) {
                w[i] = ((m[off + i * 4].toInt() and 0xFF) shl 24) or
                    ((m[off + i * 4 + 1].toInt() and 0xFF) shl 16) or
                    ((m[off + i * 4 + 2].toInt() and 0xFF) shl 8) or
                    (m[off + i * 4 + 3].toInt() and 0xFF)
            }
            for (j in 16 until 68) {
                w[j] = p1(w[j - 16] xor w[j - 9] xor rotl(w[j - 3], 15)) xor
                    rotl(w[j - 13], 7) xor w[j - 6]
            }
            for (j in 0 until 64) w1[j] = w[j] xor w[j + 4]

            var a = v[0]; var b = v[1]; var c = v[2]; var d = v[3]
            var e = v[4]; var f = v[5]; var g = v[6]; var h = v[7]
            for (j in 0 until 64) {
                val tj = if (j < 16) 0x79cc4519 else 0x7a879d8a
                val ss1 = rotl(rotl(a, 12) + e + rotl(tj, j % 32), 7)
                val ss2 = ss1 xor rotl(a, 12)
                val tt1 = ff(a, b, c, j) + d + ss2 + w1[j]
                val tt2 = gg(e, f, g, j) + h + ss1 + w[j]
                d = c; c = rotl(b, 9); b = a; a = tt1
                h = g; g = rotl(f, 19); f = e; e = p0(tt2)
            }
            v[0] = v[0] xor a; v[1] = v[1] xor b; v[2] = v[2] xor c; v[3] = v[3] xor d
            v[4] = v[4] xor e; v[5] = v[5] xor f; v[6] = v[6] xor g; v[7] = v[7] xor h
            off += 64
        }
        val out = ByteArray(32)
        for (i in 0 until 8) {
            out[i * 4] = (v[i] ushr 24).toByte()
            out[i * 4 + 1] = (v[i] ushr 16).toByte()
            out[i * 4 + 2] = (v[i] ushr 8).toByte()
            out[i * 4 + 3] = v[i].toByte()
        }
        return out
    }
}
