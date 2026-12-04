package com.tianyun.reader.data

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile

/**
 * 书籍解析：TXT / EPUB / CBZ。
 * EPUB 用 Android 自带的 XmlPullParser 解析 container.xml + OPF + XHTML，不引入第三方库。
 */
object BookParser {

    data class Result(
        val paragraphs: List<String>,
        val isComic: Boolean = false,
        val imageFiles: List<File> = emptyList(),
        val title: String = ""
    )

    fun parse(file: File, cacheDir: File): Result = when (file.extension.lowercase()) {
        "txt" -> Result(BookText.split(file), title = file.nameWithoutExtension)
        "epub" -> parseEpub(file)
        "cbz", "zip" -> parseComic(file, cacheDir)
        else -> Result(listOf("不支持的格式"))
    }

    private fun parseComic(file: File, cacheDir: File): Result {
        val outDir = File(cacheDir, "comic_${file.name.hashCode()}_${file.length()}")
        // 已经解压过就直接复用，避免每次打开漫画都重新解压一遍（大画集能差好几秒）
        val cached = outDir.listFiles()?.filter { it.isFile }?.sortedBy { it.name }
        if (!cached.isNullOrEmpty()) {
            return Result(emptyList(), isComic = true, imageFiles = cached, title = file.nameWithoutExtension)
        }

        outDir.mkdirs()
        val images = mutableListOf<File>()
        try {
            ZipFile(file).use { zip ->
                val entries = zip.entries().toList()
                    .filter { !it.isDirectory && it.name.lowercase().let { n ->
                        n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp")
                    } }
                    // 按自然序排：第2页 排在 第10页 前面（纯字典序会反过来）
                    .sortedWith(Comparator { a, b -> naturalCompare(a.name, b.name) })
                entries.forEachIndexed { index, entry ->
                    val target = File(outDir, "%04d_%s".format(index, File(entry.name).name))
                    zip.getInputStream(entry).use { input -> target.outputStream().use { output -> input.copyTo(output) } }
                    images.add(target)
                }
            }
        } catch (e: Exception) {
            outDir.deleteRecursively()
            return Result(listOf("漫画解压失败：${e.message}"), isComic = true, imageFiles = emptyList())
        }
        if (images.isEmpty()) {
            outDir.deleteRecursively()
            return Result(listOf("这个压缩包里没有找到图片"), isComic = true, imageFiles = emptyList())
        }
        return Result(emptyList(), isComic = true, imageFiles = images, title = file.nameWithoutExtension)
    }

    /** 自然排序：把数字段按数值比较，"p2" < "p10" */
    private fun naturalCompare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                val si = i
                val sj = j
                while (i < a.length && a[i].isDigit()) i++
                while (j < b.length && b[j].isDigit()) j++
                val na = a.substring(si, i).trimStart('0')
                val nb = b.substring(sj, j).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val cmp = na.compareTo(nb)
                if (cmp != 0) return cmp
            } else {
                if (ca.lowercaseChar() != cb.lowercaseChar()) {
                    return ca.lowercaseChar().compareTo(cb.lowercaseChar())
                }
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }

    private fun parseEpub(file: File): Result {
        var zip: ZipFile? = null
        try {
            zip = ZipFile(file)
            val z = zip
            // 1. 找 OPF 路径
            val container = z.getEntry("META-INF/container.xml")
                ?: return Result(listOf("EPUB 格式错误：缺少 container.xml"))
            var opfPath = ""
            z.getInputStream(container).use { stream ->
                val parser = Xml.newPullParser()
                parser.setInput(stream, "UTF-8")
                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    if (event == XmlPullParser.START_TAG && parser.name == "rootfile") {
                        opfPath = parser.getAttributeValue(null, "full-path") ?: ""
                        break
                    }
                    event = parser.next()
                }
            }
            if (opfPath.isEmpty()) return Result(listOf("EPUB 格式错误：找不到书籍结构"))

            val opfEntry = z.getEntry(opfPath) ?: return Result(listOf("EPUB 格式错误：缺少 $opfPath"))
            val baseDir = opfPath.substringBeforeLast("/", "")

            // 2. 解析 manifest(id->href) 和 spine(阅读顺序)
            val manifest = mutableMapOf<String, String>()
            val spine = mutableListOf<String>()
            var title = file.nameWithoutExtension
            z.getInputStream(opfEntry).use { stream ->
                val parser = Xml.newPullParser()
                parser.setInput(stream, "UTF-8")
                var event = parser.eventType
                var inMetadata = false
                while (event != XmlPullParser.END_DOCUMENT) {
                    when (event) {
                        XmlPullParser.START_TAG -> when (parser.name) {
                            "metadata" -> inMetadata = true
                            "title" -> if (inMetadata) {
                                val t = parser.nextText()?.trim()
                                if (!t.isNullOrEmpty()) title = t
                            }
                            "item" -> {
                                val id = parser.getAttributeValue(null, "id")
                                val href = parser.getAttributeValue(null, "href")
                                if (id != null && href != null) manifest[id] = href
                            }
                            "itemref" -> {
                                val idref = parser.getAttributeValue(null, "idref")
                                if (idref != null) spine.add(idref)
                            }
                        }
                        XmlPullParser.END_TAG -> if (parser.name == "metadata") inMetadata = false
                    }
                    event = parser.next()
                }
            }

            // 3. 按 spine 顺序提取正文段落
            val paragraphs = mutableListOf<String>()
            for (idref in spine) {
                val href = manifest[idref] ?: continue
                val fullPath = if (baseDir.isEmpty()) href else "$baseDir/$href"
                val entry = z.getEntry(fullPath) ?: continue
                z.getInputStream(entry).use { stream -> extractText(stream, paragraphs) }
            }
            val finalParagraphs = if (paragraphs.isEmpty()) listOf("未能提取到正文（可能是加密或特殊格式）")
                                  else paragraphs.filter { it.isNotBlank() }
            return Result(finalParagraphs, title = title)
        } catch (e: Exception) {
            return Result(listOf("EPUB 解析失败：${e.message}"))
        } finally {
            zip?.close()
        }
    }

    /** 从 XHTML 里取 p/h1-h6/div 的文字，去掉标签 */
    private fun extractText(stream: InputStream, out: MutableList<String>) {
        val parser = Xml.newPullParser()
        try {
            parser.setInput(stream, null)
            val captureTags = setOf("p", "h1", "h2", "h3", "h4", "h5", "h6", "div", "li")
            var event = parser.eventType
            var capturing = false
            val buffer = StringBuilder()
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> if (parser.name.lowercase() in captureTags) {
                        capturing = true
                        buffer.setLength(0)
                    }
                    XmlPullParser.TEXT -> if (capturing) buffer.append(parser.text)
                    XmlPullParser.END_TAG -> if (parser.name.lowercase() in captureTags && capturing) {
                        val text = buffer.toString().replace(Regex("\\s+"), " ").trim()
                        if (text.length > 1) out.add(text)
                        capturing = false
                        buffer.setLength(0)
                    }
                }
                event = parser.next()
            }
        } catch (e: Exception) {
            // 单个文件解析失败不影响整本书
        }
    }
}
