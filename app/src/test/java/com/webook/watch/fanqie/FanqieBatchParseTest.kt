package com.webook.watch.fanqie

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.SecureRandom
import java.util.zip.GZIPOutputStream
import java.io.ByteArrayOutputStream
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * batch_full 响应解析（纯 JVM）。
 *
 * 测试里用和真实接口一样的格式自己造加密 body：
 *   content = base64( iv(16) || AES-128-CBC(secret_key, iv, PKCS7(gzip(xhtml))) )
 * 然后调 [FanqieClient.parseBatchResponse] 看是否只拿回「请求了 + 有内容 + 能解密 + 有段落」的章。
 */
class FanqieBatchParseTest {

    private val secretHex = "00112233445566778899aabbccddeeff"

    private fun encrypt(xhtml: String): String {
        val raw = xhtml.toByteArray(Charsets.UTF_8)
        val bos = ByteArrayOutputStream()
        GZIPOutputStream(bos).use { it.write(raw) }
        val gz = bos.toByteArray()
        val iv = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(FqCrypto.hex(secretHex), "AES"), IvParameterSpec(iv))
        val ct = c.doFinal(gz)
        return FqCrypto.b64(iv + ct)
    }

    private fun chapterXhtml(title: String, paras: List<String>): String =
        "<html><body><h1>$title</h1>" + paras.joinToString("") { "<p>$it</p>" } + "</body></html>"

    private fun response(vararg entries: Pair<String, String?>): String {
        val data = JSONObject()
        for ((id, xhtml) in entries) {
            val o = JSONObject()
            when {
                xhtml == null -> o.put("content", "Invalid")
                xhtml == "" -> o.put("content", "")
                else -> o.put("content", encrypt(xhtml))
            }
            o.put("title", "t$id")
            o.put("paragraphs_num", 2)
            data.put(id, o)
        }
        return JSONObject().put("code", 0).put("message", "SUCCESS").put("data", data).toString()
    }

    @Test
    fun `满员响应返回全部章节且正文正确解密`() {
        val ids = listOf("100", "101", "102")
        val json = response(
            "100" to chapterXhtml("第1章", listOf("甲", "乙")),
            "101" to chapterXhtml("第2章", listOf("丙")),
            "102" to chapterXhtml("第3章", listOf("丁", "戊", "己"))
        )
        val got = FanqieClient.parseBatchResponse(json, ids, secretHex)
        assertEquals(ids.toSet(), got.keys)
        assertEquals(listOf("甲", "乙"), got["100"]!!.paragraphs)
        assertEquals(listOf("丁", "戊", "己"), got["102"]!!.paragraphs)
    }

    @Test
    fun `限流退化只回一章时只拿到这一章，缺的由调用方识别`() {
        // 服务端被限流时只返回请求里的第 1 个 id
        val json = response("200" to chapterXhtml("第1章", listOf("正文")))
        val got = FanqieClient.parseBatchResponse(json, listOf("200", "201", "202"), secretHex)
        assertEquals(setOf("200"), got.keys)
        assertEquals(1, got.size)
    }

    @Test
    fun `响应里多出来的或不在请求内的 key 会被忽略`() {
        val json = response(
            "300" to chapterXhtml("a", listOf("x")),
            "999" to chapterXhtml("b", listOf("y"))
        )
        val got = FanqieClient.parseBatchResponse(json, listOf("300"), secretHex)
        assertEquals(setOf("300"), got.keys)
    }

    @Test
    fun `Invalid 或空 content 的章不算拿到`() {
        val json = response(
            "400" to chapterXhtml("ok", listOf("z")),
            "401" to null,
            "402" to ""
        )
        val got = FanqieClient.parseBatchResponse(json, listOf("400", "401", "402"), secretHex)
        assertEquals(setOf("400"), got.keys)
    }

    @Test
    fun `密钥不对或密文损坏时跳过该章而不是整批抛错`() {
        val good = encrypt(chapterXhtml("ok", listOf("z")))
        val bad = FqCrypto.b64(ByteArray(40) { 7 })   // 解密会失败
        val data = JSONObject().apply {
            put("500", JSONObject().put("content", good))
            put("501", JSONObject().put("content", bad))
        }
        val json = JSONObject().put("code", 0).put("data", data).toString()
        val got = FanqieClient.parseBatchResponse(json, listOf("500", "501"), secretHex)
        assertEquals(setOf("500"), got.keys)
    }

    @Test
    fun `解密后没有段落（空 html）的章不算拿到`() {
        val json = response("600" to "<html><body></body></html>")
        val got = FanqieClient.parseBatchResponse(json, listOf("600"), secretHex)
        assertTrue(got.isEmpty())
    }

    @Test
    fun `空 body 抛出可读的限流错误`() {
        for (bad in listOf("", "   ")) {
            try {
                FanqieClient.parseBatchResponse(bad, listOf("1"), secretHex)
                fail("空响应应抛错")
            } catch (e: RuntimeException) {
                assertTrue(e.message!!.contains("限流"))
            }
        }
    }

    @Test
    fun `非 JSON 或业务错误码给出可读错误`() {
        try {
            FanqieClient.parseBatchResponse("<html>502</html>", listOf("1"), secretHex)
            fail()
        } catch (e: RuntimeException) {
            assertTrue(e.message!!.contains("格式异常"))
        }
        try {
            FanqieClient.parseBatchResponse("""{"code":-1,"message":"参数错误"}""", listOf("1"), secretHex)
            fail()
        } catch (e: RuntimeException) {
            assertTrue(e.message!!.contains("参数错误"))
        }
    }

    @Test
    fun `data 为空或缺失时返回空 map 不抛错`() {
        assertTrue(FanqieClient.parseBatchResponse("""{"code":0,"data":{}}""", listOf("1"), secretHex).isEmpty())
        assertTrue(FanqieClient.parseBatchResponse("""{"code":0,"message":"ok"}""", listOf("1"), secretHex).isEmpty())
    }

    @Test
    fun `批量上限是 25 章`() {
        assertEquals(25, FanqieClient.BATCH_SIZE)
        assertEquals(25, FanqieWorkStore.DEFAULT_GROUP_SIZE)   // 一个落盘组 = 一次请求
    }

    /* ---------------- 设备被风控（整批 Invalid）识别 ---------------- */

    @Test
    fun `请求的章全是 Invalid 时判定为正文取不到（密钥过期）`() {
        val ids = listOf("700", "701", "702")
        val json = response("700" to null, "701" to null, "702" to null)
        assertTrue(FanqieClient.isContentUnavailable(json, ids))
        // 真实风控响应里的 crypt_status=2 也认
        val data = JSONObject()
        for (id in ids) data.put(id, JSONObject().put("content", "Invalid").put("crypt_status", 2).put("code", 0))
        val real = JSONObject().put("code", 0).put("message", "SUCCESS").put("data", data).toString()
        assertTrue(FanqieClient.isContentUnavailable(real, ids))
    }

    @Test
    fun `有任意一章正常内容就不算正文取不到（密钥过期）`() {
        val json = response(
            "710" to chapterXhtml("ok", listOf("z")),
            "711" to null
        )
        assertTrue(!FanqieClient.isContentUnavailable(json, listOf("710", "711")))
    }

    @Test
    fun `空响应、空 data、错误码都不算正文取不到（密钥过期）（交给原有限流路径处理）`() {
        assertTrue(!FanqieClient.isContentUnavailable("", listOf("1")))
        assertTrue(!FanqieClient.isContentUnavailable("""{"code":0,"data":{}}""", listOf("1")))
        assertTrue(!FanqieClient.isContentUnavailable("""{"code":-1,"message":"err"}""", listOf("1")))
        assertTrue(!FanqieClient.isContentUnavailable("""{"code":0,"data":{"1":{"content":"Invalid"}}}""", listOf("2")))
        assertTrue(!FanqieClient.isContentUnavailable("<html>502</html>", listOf("1")))
    }

    @Test
    fun `正常加密响应不算正文取不到（密钥过期）`() {
        val json = response("720" to chapterXhtml("第1章", listOf("正文")))
        assertTrue(!FanqieClient.isContentUnavailable(json, listOf("720")))
    }
}
