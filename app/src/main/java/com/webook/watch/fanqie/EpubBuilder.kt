package com.webook.watch.fanqie

import java.io.File
import java.io.FileOutputStream
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * 把下载下来的章节拼成标准 EPUB 3（EPUB2 兼容）文件。
 *
 * 结构按现有 BookParser.epubToBook 的读取方式对齐：
 *   META-INF/container.xml → OEBPS/content.opf → spine 里的每个 xhtml 一章。
 * 这本 EPUB 每个章节一个 xhtml，正文是 `<p>` 段落；没有嵌图（番茄正文是纯文字）。
 *
 * 为什么输出 EPUB 而不是直接写 txt：
 *   - 章节天然分开，腕上书的目录/续读/进度都是章节级的
 *   - 书名、作者、封面（如果有）都能带进去
 */
object EpubBuilder {

    data class Book(
        val title: String,
        val author: String,
        val chapters: List<com.webook.watch.data.Chapter>,
        val coverBytes: ByteArray? = null,
        val coverExt: String = "jpg",
        val language: String = "zh-CN",
        val identifier: String = "urn:uuid:" + java.util.UUID.randomUUID().toString()
    )

    private fun xmlEscape(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    private fun chapterXhtml(index: Int, title: String, paragraphs: List<String>): String {
        val sb = StringBuilder(1024)
        sb.append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
        sb.append("<!DOCTYPE html>\n")
        sb.append("<html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\">\n")
        sb.append("<head><title>").append(xmlEscape(cleanXml(title))).append("</title></head>\n")
        sb.append("<body>\n<h1>").append(xmlEscape(cleanXml(title))).append("</h1>\n")
        for (p in paragraphs) {
            sb.append("<p>").append(xmlEscape(cleanXml(p))).append("</p>\n")
        }
        sb.append("</body>\n</html>\n")
        return sb.toString()
    }

    /** 去掉 XML 1.0 不允许的控制字符（接口正文偶尔带出来会让阅读器解析失败）。 */
    private fun cleanXml(s: String): String = buildString(s.length) {
        for (c in s) if (c == '\n' || c == '\r' || c == '\t' || c.code >= 0x20) append(c)
    }

    /** 一次给全章节的便捷写法（测试 / 小书用）。大书请用按需取章的 [write] 重载。 */
    fun write(out: File, book: Book) {
        write(
            out = out,
            title = book.title,
            author = book.author,
            chapterCount = book.chapters.size,
            chapterAt = { book.chapters[it] },
            coverBytes = book.coverBytes,
            coverExt = book.coverExt,
            language = book.language,
            identifier = book.identifier
        )
    }

    /**
     * 流式写一本 EPUB：章节不预先堆在内存里，写第 i 章时才调用 [chapterAt]。
     *
     * 分组下载完几千章之后，章节已经按组存在磁盘上了；这里按章号取一组、写一组，
     * 峰值内存 = 一组章（外加少量元数据），不会因为「最后拼一本」而把整本书读进堆。
     *
     * ⚠️ 用 ZipOutputStream 逐个写 entry（STORED/无压缩的 mimetype 放第一个）；
     * [chapterAt] 必须对 0 until [chapterCount] 的每个序号返回章节，否则抛错、不写残书。
     */
    fun write(
        out: File,
        title: String,
        author: String,
        chapterCount: Int,
        chapterAt: (Int) -> com.webook.watch.data.Chapter,
        coverBytes: ByteArray? = null,
        coverExt: String = "jpg",
        language: String = "zh-CN",
        identifier: String = "urn:uuid:" + java.util.UUID.randomUUID().toString()
    ) {
        out.parentFile?.mkdirs()
        val part = File(out.parentFile, out.name + ".part")
        if (part.exists()) part.delete()
        ZipOutputStream(FileOutputStream(part)).use { zip ->
            // 1. mimetype 必须是第一个 entry 且不压缩
            val mime = "application/epub+zip".toByteArray(Charsets.US_ASCII)
            val me = ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mime.size.toLong()
                compressedSize = mime.size.toLong()
                crc = CRC32().apply { update(mime) }.value
            }
            zip.putNextEntry(me); zip.write(mime); zip.closeEntry()

            // 2. container.xml
            zip.putText("META-INF/container.xml", """<?xml version="1.0" encoding="utf-8"?>
<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
  <rootfiles>
    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
  </rootfiles>
</container>
""")
            zip.putText("OEBPS/style.css", "body{font-family:serif;line-height:1.6;margin:1em} h1{font-size:1.3em;margin:0 0 1em} p{text-indent:2em;margin:0 0 .6em}")

            // 3. 章节
            val manifest = StringBuilder()
            val spine = StringBuilder()
            val n = chapterCount
            // 先收集标题给 ncx 用（不保留正文，只有字符串标题）
            val titles = arrayOfNulls<String>(n)
            for (i in 0 until n) {
                val ch = chapterAt(i)
                val id = "c%d".format(i)
                val href = "text/ch%05d.xhtml".format(i)
                zip.putText("OEBPS/$href", chapterXhtml(i, ch.title, ch.paragraphs))
                manifest.append("    <item id=\"$id\" href=\"$href\" media-type=\"application/xhtml+xml\"/>\n")
                spine.append("    <itemref idref=\"$id\"/>\n")
                titles[i] = ch.title
            }

            // 4. 封面（可选）
            var coverManifest = ""
            var coverMeta = ""
            if (coverBytes != null && coverBytes.isNotEmpty()) {
                val ext = coverExt.lowercase().ifEmpty { "jpg" }
                val href = "cover.$ext"
                val media = if (ext == "png") "image/png" else "image/jpeg"
                zip.putBytes("OEBPS/$href", coverBytes)
                coverManifest = "    <item id=\"cover-image\" href=\"$href\" media-type=\"$media\" properties=\"cover-image\"/>\n"
                coverMeta = "    <meta name=\"cover\" content=\"cover-image\"/>\n"
            }

            // 5. content.opf
            val opf = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
                append("<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\" unique-identifier=\"bookid\">\n")
                append("  <metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\n")
                append("    <dc:title>").append(xmlEscape(title)).append("</dc:title>\n")
                append("    <dc:creator>").append(xmlEscape(author)).append("</dc:creator>\n")
                append("    <dc:language>").append(xmlEscape(language)).append("</dc:language>\n")
                append("    <dc:identifier id=\"bookid\">").append(xmlEscape(identifier)).append("</dc:identifier>\n")
                append(coverMeta)
                append("  </metadata>\n")
                append("  <manifest>\n")
                append("    <item id=\"ncx\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/>\n")
                append("    <item id=\"style\" href=\"style.css\" media-type=\"text/css\"/>\n")
                append(coverManifest)
                append(manifest)
                append("  </manifest>\n")
                append("  <spine toc=\"ncx\">\n")
                append(spine)
                append("  </spine>\n")
                append("</package>\n")
            }
            zip.putText("OEBPS/content.opf", opf)

            // 6. toc.ncx
            val ncx = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
                append("<ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\" version=\"2005-1\">\n")
                append("  <head><meta name=\"dtb:uid\" content=\"").append(xmlEscape(identifier)).append("\"/></head>\n")
                append("  <docTitle><text>").append(xmlEscape(title)).append("</text></docTitle>\n")
                append("  <navMap>\n")
                for (i in 0 until n) {
                    append("    <navPoint id=\"np").append(i).append("\" playOrder=\"").append(i + 1).append("\">\n")
                    append("      <navLabel><text>").append(xmlEscape(titles[i] ?: "")).append("</text></navLabel>\n")
                    append("      <content src=\"text/ch%05d.xhtml\"/>\n".format(i))
                    append("    </navPoint>\n")
                }
                append("  </navMap>\n")
                append("</ncx>\n")
            }
            zip.putText("OEBPS/toc.ncx", ncx)
        }
        // 写完才替换正式文件：中途失败不会留下半个 epub 被当成成品
        if (out.exists()) out.delete()
        if (!part.renameTo(out)) {
            part.copyTo(out, overwrite = true)
            part.delete()
        }
    }

    private fun ZipOutputStream.putText(name: String, text: String) =
        putBytes(name, text.toByteArray(Charsets.UTF_8))

    private fun ZipOutputStream.putBytes(name: String, bytes: ByteArray) {
        putNextEntry(ZipEntry(name))
        write(bytes)
        closeEntry()
    }
}
