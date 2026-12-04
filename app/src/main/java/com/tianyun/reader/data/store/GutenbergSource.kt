package com.tianyun.reader.data.store

import org.json.JSONObject
import java.net.URLEncoder

/**
 * 古登堡公版书城（Gutendex API）。
 * 完全公有领域，零版权风险；中文书约 440 种（四大名著、鲁迅等）。
 * API 文档：https://gutendex.com
 */
class GutenbergSource(override val config: BookSource) : StoreSource {

    override fun search(query: String, comic: Boolean): List<StoreBook> {
        // 古登堡只有文字公版书，没有漫画
        if (comic) return emptyList()
        val q = if (query.isBlank()) "" else URLEncoder.encode(query, "UTF-8")
        val url = if (q.isEmpty()) {
            "${config.url.trimEnd('/')}/books?languages=zh&sort=popular"
        } else {
            "${config.url.trimEnd('/')}/books?languages=zh&search=$q"
        }
        val json = JSONObject(Net.get(url))
        val results = json.optJSONArray("results") ?: return emptyList()
        return (0 until results.length()).mapNotNull { i ->
            val o = results.optJSONObject(i) ?: return@mapNotNull null
            val title = o.optString("title").ifBlank { return@mapNotNull null }
            val author = o.optJSONArray("authors")
                ?.let { arr -> (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("name") } }
                ?.joinToString("、")
                ?.ifBlank { "佚名" } ?: "佚名"
            val id = o.optInt("id")
            val formats = o.optJSONObject("formats") ?: JSONObject()
            val dl = pickDownload(formats) ?: return@mapNotNull null
            val cover = formats.optString("image/jpeg").ifBlank { formats.optString("image/png") }
            val intro = (o.optJSONArray("subjects")?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optString(it).takeIf { s -> s.isNotBlank() } }
            } ?: emptyList()).take(3).joinToString(" · ")
            StoreBook(
                key = "gutenberg_$id",
                title = title,
                author = author,
                intro = intro.ifBlank { "古登堡公版书 · 全文免费" },
                coverUrl = cover,
                downloadUrl = dl.first,
                format = dl.second,
                sourceId = config.id,
                sourceName = config.name,
                isComic = false
            )
        }
    }

    override fun download(book: StoreBook): ByteArray = Net.download(book.downloadUrl)

    /** 优先 EPUB（排版好），其次 UTF-8 纯文本 */
    private fun pickDownload(formats: JSONObject): Pair<String, String>? {
        val epub = formats.optString("application/epub+zip")
        if (epub.startsWith("http")) return epub to "epub"
        val txt = formats.optString("text/plain; charset=utf-8")
            .ifBlank { formats.optString("text/plain; charset=us-ascii") }
            .ifBlank { formats.optString("text/plain") }
        if (txt.startsWith("http")) return txt to "txt"
        val html = formats.optString("text/html")
        if (html.startsWith("http")) return html to "txt"
        return null
    }
}
