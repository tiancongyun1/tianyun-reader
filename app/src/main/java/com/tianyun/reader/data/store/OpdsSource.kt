package com.tianyun.reader.data.store

import android.util.Xml
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream

/**
 * OPDS 目录源（Atom XML 标准）。
 * 内置文渊阁中文公版 OPDS，也支持用户自填任意 OPDS 地址（含自建 Calibre 书房）。
 * 解析 entry / title / author / summary / link(rel=acquisition)，取 EPUB/PDF 直链。
 */
class OpdsSource(override val config: BookSource) : StoreSource {

    override fun search(query: String, comic: Boolean): List<StoreBook> {
        val feedUrl = config.url
        var xml = Net.get(feedUrl)
        // OPDS 标准搜索模板：{?q} 或 ?q=；用户填的源若支持搜索就走搜索，否则本地过滤
        val searchLink = Regex("""<link[^>]*rel="search"[^>]*href="([^"]+)"""", RegexOption.IGNORE_CASE)
            .find(xml)?.groupValues?.get(1)
        if (query.isNotBlank() && !searchLink.isNullOrBlank()) {
            val template = Net.abs(feedUrl, searchLink)
            val url = template.replace("{?q}", "?q=${java.net.URLEncoder.encode(query, "UTF-8")}")
                .replace("{q}", java.net.URLEncoder.encode(query, "UTF-8"))
            xml = Net.get(url)
        }
        val books = parseFeed(xml, feedUrl)
        return if (query.isBlank()) books else books.filter {
            it.title.contains(query, ignoreCase = true) || it.author.contains(query, ignoreCase = true)
        }
    }

    override fun download(book: StoreBook): ByteArray = Net.download(book.downloadUrl)

    private fun parseFeed(xml: String, base: String): List<StoreBook> {
        val parser = Xml.newPullParser()
        parser.setInput(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)), null)
        val out = mutableListOf<StoreBook>()
        var title = ""
        var author = ""
        var summary = ""
        var cover = ""
        var links = mutableListOf<Pair<String, String>>()
        var inEntry = false
        var tag = ""

        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            if (event == XmlPullParser.START_TAG) {
                tag = parser.name
                if (tag == "entry") {
                    inEntry = true
                    title = ""; author = ""; summary = ""; cover = ""; links = mutableListOf()
                } else if (inEntry && tag == "link") {
                    val rel = parser.getAttributeValue(null, "rel").orEmpty()
                    val href = parser.getAttributeValue(null, "href").orEmpty()
                    val type = parser.getAttributeValue(null, "type").orEmpty()
                    when {
                        rel.contains("acquisition") || rel == "http://opds-spec.org/acquisition" ->
                            links.add(Net.abs(base, href) to type)
                        rel.contains("image") || type.startsWith("image/") ->
                            cover = Net.abs(base, href)
                    }
                }
            } else if (event == XmlPullParser.TEXT && inEntry) {
                val text = parser.text?.trim().orEmpty()
                if (text.isNotBlank()) when (tag) {
                    "title" -> title += text
                    "name" -> author += text
                    "summary", "content" -> summary += text
                }
            } else if (event == XmlPullParser.END_TAG && parser.name == "entry" && inEntry) {
                val dl = pickLink(links)
                if (title.isNotBlank() && dl != null) {
                    out.add(
                        StoreBook(
                            key = "${config.id}_${dl.first.hashCode()}",
                            title = title,
                            author = author.ifBlank { "佚名" },
                            intro = summary.take(180).ifBlank { "OPDS 公版书目" },
                            coverUrl = cover,
                            downloadUrl = dl.first,
                            format = dl.second,
                            sourceId = config.id,
                            sourceName = config.name,
                            isComic = false
                        )
                    )
                }
                inEntry = false
            }
            event = parser.next()
        }
        return out
    }

    private fun pickLink(links: List<Pair<String, String>>): Pair<String, String>? =
        links.firstOrNull { it.second.contains("epub") }?.let { it.first to "epub" }
            ?: links.firstOrNull { it.second.contains("pdf") }?.let { it.first to "pdf" }
            ?: links.firstOrNull { it.second.contains("zip") }?.let { it.first to "cbz" }
            ?: links.firstOrNull()?.let { it.first to "txt" }
}
