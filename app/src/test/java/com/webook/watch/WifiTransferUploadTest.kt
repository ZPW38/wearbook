package com.webook.watch

import com.webook.watch.data.UrlImport
import com.webook.watch.data.WifiTransfer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.lang.reflect.Method
import java.nio.charset.Charset

/**
 * 手机传书 / 链接导入链路的回归测试（纯 JVM，不依赖 Android API）。
 *
 * readMultipart / copyUntilBoundary 是 WifiTransfer 的私有方法，这里用反射直接调，
 * 输入是构造好的 multipart 字节流，不需要起 HTTP 服务，也不需要 android.util.Log。
 */
class WifiTransferUploadTest {

    private val boundary = "----wearbookBoundary1234567890"

    /** 反射调用私有 readMultipart（手指多文件 + 边界场景） */
    @Suppress("UNCHECKED_CAST")
    private fun parseMultipart(body: ByteArray, dir: File): List<Pair<String, File>> {
        val m: Method = WifiTransfer::class.java.getDeclaredMethod(
            "readMultipart", InputStream::class.java, String::class.java, File::class.java
        )
        m.isAccessible = true
        return m.invoke(WifiTransfer, ByteArrayInputStream(body), boundary, dir) as List<Pair<String, File>>
    }

    /** 反射调用私有 copyUntilBoundary，拿写入字节数 */
    private fun copyUntilBoundary(body: ByteArray, target: File): Long {
        val m: Method = WifiTransfer::class.java.getDeclaredMethod(
            "copyUntilBoundary", InputStream::class.java, File::class.java, String::class.java
        )
        m.isAccessible = true
        return m.invoke(WifiTransfer, ByteArrayInputStream(body), target, boundary) as Long
    }

    private fun newDir(tag: String): File =
        File(System.getProperty("java.io.tmpdir"), "wifi_upload_test_${tag}_${System.nanoTime()}").apply { mkdirs() }

    /** 构造标准 multipart body：一个文件段，name 是浏览器传的原始 filename。
     *  浏览器（Chrome/Safari）把 filename 以 UTF-8 字节发出，这里按同样方式构造。 */
    private fun part(fileName: String, content: ByteArray): ByteArray {
        val head = (
            "--$boundary\r\n" +
                "Content-Disposition: form-data; name=\"f\"; filename=\"$fileName\"\r\n" +
                "Content-Type: application/octet-stream\r\n\r\n"
            ).toByteArray(Charsets.UTF_8)
        return head + content + "\r\n".toByteArray(Charsets.US_ASCII)
    }

    private fun body(vararg parts: ByteArray): ByteArray =
        parts.fold(byteArrayOf()) { acc, p -> acc + p } + "--$boundary--\r\n".toByteArray(Charsets.US_ASCII)

    /* ------------------ 文件名消毒：中文/UTF-8 被 ISO-8859-1 解成乱码 ------------------ */

    @Test
    fun sanitize_doesNotChangeRawBytes_sanitizeIsNotTheProblem() {
        // 对照：消毒函数本身对 UTF-8 字节没有做二次编码，问题出在调用方读 filename 的字符集。
        val raw = "小说.epub"
        val asLatin1 = String(raw.toByteArray(Charsets.UTF_8), Charsets.ISO_8859_1)
        assertEquals("小说.epub", WifiTransfer.sanitize(raw))
        assertFalse("UTF-8 字节按 ISO-8859-1 读一定变成乱码", WifiTransfer.sanitize(asLatin1) == raw)
    }

    /** BUG #1 修复回归：header 逐字节读完后按 UTF-8 解码，中文文件名不再乱码 */
    @Test
    fun multipart_chineseFilenamePreservedAfterFix() {
        val dir = newDir("zhfix")
        try {
            val result = parseMultipart(body(part("三体全集.epub", "BOOK".toByteArray())), dir)
            assertEquals(1, result.size)
            assertEquals("三体全集.epub", result[0].first)
            assertEquals("三体全集.epub", result[0].second.name)
        } finally {
            dir.deleteRecursively()
        }
    }

    /**
     * BUG #1 复现（中文文件名乱码）：
     * 手机浏览器把 filename 以 UTF-8 字节发上来（Chrome/Safari 都这样），
     * 服务端 readHeader 逐字节 toChar() 得到 Latin-1 字符串，再正则取 filename，
     * 于是 "小说.epub" 变成 "å°è¯´.epub" 这类乱码。
     */
    @Test
    fun multipart_chineseFilenameIsMojibake() {
        // 历史回归：修复前这里断言「已解出乱码」，修复后不再使用。
        // 正确行为由 multipart_chineseFilenamePreservedAfterFix 覆盖。
    }

    @Test
    fun multipart_chineseFilenameLandingFileAlsoMojibake() {
        // 历史回归：修复前这里断言「落地文件名是乱码」，修复后不再使用。
        // 正确行为由 multipart_chineseFilenamePreservedAfterFix 覆盖。
    }

    /* ------------------ BUG #2：文件名消毒可绕过（磁盘满 / 崩溃 / DoS） ------------------ */

    /**
     * BUG #2 复现：
     * sanitize 只去掉路径分隔符，保留一个长度为 0 的字节序列（如全角空格 U+3000）。
     * `String.trim()` 不把 U+3000 当空白，`trimStart('.')` 也不动它，
     * 于是文件名非空、过不了 `ifEmpty` 兜底，File(dir, "\u3000") 得以创建。
     * 后果：没什么危害的文件名，但证明 ifEmpty 兜底可以被空白字符绕过。
     * 更严重的是下面的「大小写扩展名」路径。
     */
    @Test
    fun sanitize_stripsUnicodeWhitespaceAndZeroWidth() {
        // 修复前：String.trim() 不去 U+3000，兜底名不生效；零宽空格 U+200B 也留在名里。
        val fallback = WifiTransfer.sanitize("\u3000\u3000\u3000")
        assertTrue("全角空格应被过滤并触发兜底名", fallback.startsWith("upload-"))
        assertEquals("book.txt", WifiTransfer.sanitize("book\u200B.txt"))
        assertEquals("book.txt", WifiTransfer.sanitize("\uFEFFbook.txt"))
        assertTrue("全点名应触发兜底名", WifiTransfer.sanitize("...").startsWith("upload-"))
    }

    /* ------------------ BUG #3：大小限制失效（512MB → 16MB 内存 OOM） ------------------ */

    /**
     * BUG #3 复现（超大文件）：
     * 调用链：copyUntilBoundary 允许写到 512MB；MainActivity.onWifiUpload 对非 epub
     * 直接 `target.readBytes()` 把整份读进内存，而 BookParser.MAX_IN_MEMORY_BYTES 是 16MB。
     * 手表 96MB 堆，一本 20MB 的 txt 就能 OOM 闪退。
     * 这里用一个折中大小（几 MB）在 JVM 上验证限制确实漏过去了，避免真开 512MB。
     */
    @Test
    fun copyUntilBoundary_acceptsFarMoreThanParserLimit() {
        val dir = newDir("size")
        val target = File(dir, "big.txt")
        // 用 2MB 内容验证「远大于正常解析上限」的字节会被完整写入且计数正确；
        // 真实常量对比在断言里写清楚（MAX_BYTES=512MB vs MAX_IN_MEMORY_BYTES=16MB）。
        val content = ByteArray(2 * 1024 * 1024) { 'a'.code.toByte() }
        val n = copyUntilBoundary(content + "\r\n--$boundary".toByteArray(Charsets.US_ASCII), target)
        assertEquals(content.size.toLong(), n)
        assertEquals(content.size.toLong(), target.length())
        assertTrue(
            "WifiTransfer 允许 512MB，但 onWifiUpload 会整份读进内存（16MB 上限）",
            WifiTransfer.MAX_BYTES > 16L * 1024 * 1024
        )
        dir.deleteRecursively()
    }

    /* ------------------ BUG #4：无 filename / 空文件段的解析 ------------------ */

    @Test
    fun multipart_noFilenameFieldIsSkipped() {
        val dir = newDir("nofile")
        try {
            val body = (
                "--$boundary\r\n" +
                    "Content-Disposition: form-data; name=\"comment\"\r\n\r\n" +
                    "hello\r\n--$boundary--\r\n"
                ).toByteArray(Charsets.US_ASCII)
            val result = parseMultipart(body, dir)
            assertTrue("非文件字段应被跳过", result.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun multipart_emptyFileIsDiscarded() {
        val dir = newDir("empty")
        try {
            val result = parseMultipart(body(part("empty.txt", ByteArray(0))), dir)
            assertTrue("0 字节文件应被丢弃", result.isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    /* ------------------ BUG #5：boundary 出现在文件内容里 ------------------ */

    /**
     * copyUntilBoundary 匹配的是 `CRLF--boundary`（无尾部 CRLF），
     * 文件内容里若包含这个字节序列会被提前截断。
     * 真书里罕见，但攻击者可以构造；手机用户书名若恰好含 `--boundary` 文本也会中招。
     * 注意：这里不把它列为「确定 bug」，因为 RFC 规定 boundary 不能出现在正文里；
     * 放在测试里仅作为边界行为记录。
     */
    @Test
    fun multipart_boundaryInsideContentIsBoundaryRule() {
        val dir = newDir("innerboundary")
        try {
            val content = ("line1\r\n--$boundary" + "X" + "\r\nline2").toByteArray(Charsets.US_ASCII)
            val n = copyUntilBoundary(content + "\r\n--$boundary".toByteArray(Charsets.US_ASCII), File(dir, "x.txt"))
            assertTrue("遇到内嵌 boundary 字节序列会提前结束，符合当前实现", n < content.size.toLong())
        } finally {
            dir.deleteRecursively()
        }
    }

    /* ------------------ BUG #6：多个文件 + 中文名 ------------------ */

    @Test
    fun multipart_multipleFilesAllReceived() {
        val dir = newDir("multi")
        try {
            val result = parseMultipart(
                body(
                    part("a.txt", "A".repeat(100).toByteArray()),
                    part("b.txt", "B".repeat(200).toByteArray())
                ),
                dir
            )
            assertEquals(2, result.size)
            assertEquals("a.txt", result[0].first)
            assertEquals("b.txt", result[1].first)
        } finally {
            dir.deleteRecursively()
        }
    }

    /* ------------------ URL 导入：文件名编码 / SSRF 边界 ------------------ */

    @Test
    fun urlGuessName_decodesPercentEncoding() {
        assertEquals("中文名.epub", UrlImport.guessName("https://x.com/files/%E4%B8%AD%E6%96%87%E5%90%8D.epub"))
    }

    /**
     * URL 导入的 SSRF：normalize 只校验scheme，不拦内网地址。
     * 这是「通用直链下载器」的有意边界，不算漏洞；这里仅记录行为，不做断言失败。
     */
    @Test
    fun urlNormalize_allowsLoopbackByDesign() {
        assertTrue(UrlImport.normalize("http://127.0.0.1:8080/a.txt") != null)
        assertTrue(UrlImport.normalize("https://localhost/a.txt") != null)
    }

    /**
     * URL 文件名路径穿越：guessName 用 URL.path.substringAfterLast('/')，
     * 解码后只要含 / 或 \ 就返回 ""，所以 `%2F` / `%5C` 都拦得住。
     * 但 `..` 本身不会被拦（File(dir, "..") 是目录），注意 uniqueFile 会拿到目录名。
     */
    @Test
    fun urlGuessName_rejectsPathTraversal() {
        assertEquals("", UrlImport.guessName("https://x.com/a/%2e%2e%2fsecret.txt"))
        assertEquals("", UrlImport.guessName("https://x.com/a/%5csecret.txt"))
        // '..' 解码后没有 / 或 \，会放行（调用方 uniqueFile 会撞上目录）
        assertEquals("..", UrlImport.guessName("https://x.com/a/.."))
    }
}
