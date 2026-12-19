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
        sb.append("<head><title>").append(xmlEscape(title)).append("</title></head>\n")
        sb.append("<body>\n<h1>").append(xmlEscape(title)).append("</h1>\n")
        for (p in paragraphs) {
            sb.append("<p>").append(xmlEscape(p)).append("</p>\n")
        }
        sb.append("</body>\n</html>\n")
        return sb.toString()
    }

    /**
     * 写 EPUB 到 [out]。
     *
     * ⚠️ 用 ZipOutputStream 逐个写 entry（STORED/无压缩的 mimetype 放第一个）；
     * 章节多的时候不把整本书拼成一个巨大字符串，避免手表 96MB 堆被撑爆。
     */
    fun write(out: File, book: Book) {
        out.parentFile?.mkdirs()
        ZipOutputStream(FileOutputStream(out)).use { zip ->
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
            val n = book.chapters.size
            for (i in 0 until n) {
                val ch = book.chapters[i]
                val id = "c%d".format(i)
                val href = "text/ch%05d.xhtml".format(i)
                zip.putText("OEBPS/$href", chapterXhtml(i, ch.title, ch.paragraphs))
                manifest.append("    <item id=\"$id\" href=\"$href\" media-type=\"application/xhtml+xml\"/>\n")
                spine.append("    <itemref idref=\"$id\"/>\n")
            }

            // 4. 封面（可选）
            var coverManifest = ""
            var coverMeta = ""
            if (book.coverBytes != null && book.coverBytes.isNotEmpty()) {
                val ext = book.coverExt.lowercase().ifEmpty { "jpg" }
                val href = "cover.$ext"
                val media = if (ext == "png") "image/png" else "image/jpeg"
                zip.putBytes("OEBPS/$href", book.coverBytes)
                coverManifest = "    <item id=\"cover-image\" href=\"$href\" media-type=\"$media\" properties=\"cover-image\"/>\n"
                coverMeta = "    <meta name=\"cover\" content=\"cover-image\"/>\n"
            }

            // 5. content.opf
            val opf = buildString {
                append("<?xml version=\"1.0\" encoding=\"utf-8\"?>\n")
                append("<package xmlns=\"http://www.idpf.org/2007/opf\" version=\"2.0\" unique-identifier=\"bookid\">\n")
                append("  <metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\">\n")
                append("    <dc:title>").append(xmlEscape(book.title)).append("</dc:title>\n")
                append("    <dc:creator>").append(xmlEscape(book.author)).append("</dc:creator>\n")
                append("    <dc:language>").append(xmlEscape(book.language)).append("</dc:language>\n")
                append("    <dc:identifier id=\"bookid\">").append(xmlEscape(book.identifier)).append("</dc:identifier>\n")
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
                append("  <head><meta name=\"dtb:uid\" content=\"").append(xmlEscape(book.identifier)).append("\"/></head>\n")
                append("  <docTitle><text>").append(xmlEscape(book.title)).append("</text></docTitle>\n")
                append("  <navMap>\n")
                for (i in 0 until n) {
                    append("    <navPoint id=\"np").append(i).append("\" playOrder=\"").append(i + 1).append("\">\n")
                    append("      <navLabel><text>").append(xmlEscape(book.chapters[i].title)).append("</text></navLabel>\n")
                    append("      <content src=\"text/ch%05d.xhtml\"/>\n".format(i))
                    append("    </navPoint>\n")
                }
                append("  </navMap>\n")
                append("</ncx>\n")
            }
            zip.putText("OEBPS/toc.ncx", ncx)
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
