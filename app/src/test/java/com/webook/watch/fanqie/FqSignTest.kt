package com.webook.watch.fanqie

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 签名算法回归测试：测试向量与公开参考实现（hehecat/fq-api 的 Rust #[test]）逐字节一致。
 * 这些向量一固死，SM3 / Simon / AES-CBC / protobuf / XOR / 反转 任何一处写错都会立刻红。
 */
class FqSignTest {

    @Test
    fun `SM3 空串标准向量`() {
        assertEquals(
            "1ab21d8355cfa17f8e61194831e81a8f22bec8c728fefb747ed035eb5082aa2b",
            FqSign.toHexLower(Sm3.hash(ByteArray(0)))
        )
    }

    @Test
    fun `SM3 abc 标准向量`() {
        assertEquals(
            "66c7f0f462eeedd9d1f2d46bdc10e4e24167c4875cf2f7a2297da02b8f4ba8e0",
            FqSign.toHexLower(Sm3.hash("abc".toByteArray()))
        )
    }

    @Test
    fun `argus protobuf 与参考实现一致`() {
        val pb = FqSign.buildArgusPb(
            "iid=1&device_id=2", 1764500000L, "2",
            "7.3.7.33", "P30", "12", 123456789
        )
        assertEquals(
            "08d2a4808204100218959aef3a2204313936372a0132320a313631313932313736343a08372e332e372e333342147630342e30342e30352d6f762d616e64726f696448c094a04052080000000000000000580060c088e1920d6a06106e34a2b8c77206a045fb668165a001e205ba011b0a03503330120231321a0a676f6f676c65706c617920808080c004",
            FqSign.toHexLower(pb)
        )
    }

    @Test
    fun `完整 X-Argus 与参考实现逐字节一致`() {
        val a = FqSign.encryptArgus(
            "iid=1&device_id=2", 1764500000L, "2",
            "7.3.7.33", "P30", "12", 123456789
        )
        assertEquals(
            "8oH09jiLS6l+kzSlpIAgMqnTdJ2HQQFeBsgN2LMy3/87RqDNHuYraZktW5SE28oXxw62nkQDKU5cgnV5LNDbccjg02WDdrcaM9l04aGcT4rG6+lXO2iOk9f1e/YZoXM7I1RULFttfVMZPvldIGIkkl/yLbegZW+37UWc3tLk+zyIC3Zjb2ZW3OjoxJEiOFOGHbsijzuXu4gNFoy9WoJtfObOzDXd1cOmcO/BXQAgEceCfQ==",
            a
        )
    }

    @Test
    fun `X-Ladon 输出稳定且非空`() {
        val l = FqSign.encryptLadon(1764500000L, byteArrayOf(1, 2, 3, 4))
        // 4 随机字节 + 至少一个 16 字节块（明文 "khronos-1611921764-3019" 刚好 32 字节 → 2 块）
        // 所以解出来是 4 + 32 = 36 字节，base64 是 48 个字符
        assertEquals(36, java.util.Base64.getDecoder().decode(l).size)
        assertEquals(48, l.length)
    }

    @Test
    fun `X-Ladon 相同输入两次结果一致`() {
        val r = byteArrayOf(9, 8, 7, 6)
        assertEquals(
            FqSign.encryptLadon(1764500000L, r),
            FqSign.encryptLadon(1764500000L, r)
        )
    }
}
