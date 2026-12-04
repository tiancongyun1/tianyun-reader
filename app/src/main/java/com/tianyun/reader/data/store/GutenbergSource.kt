package com.tianyun.reader.data.store

import org.json.JSONObject
import java.net.URLEncoder

/**
 * 古登堡公版书城（Gutendex API）。
 * 完全公有领域，零版权风险；中文书约 440 种（四大名著、鲁迅等）。
 * API 文档：https://gutendex.com
 *
 * 分页：接口每页 32 本，中文共 444 本。首屏只取第 1 页保证秒开，
 * 需要更多时再取下一页（见 SearchAggregator.search 的 page 参数）。
 */
class GutenbergSource(override val config: BookSource) : StoreSource {

    override fun search(query: String, comic: Boolean): List<StoreBook> = searchPage(query, comic, 1)

    override fun searchPage(query: String, comic: Boolean, page: Int): List<StoreBook> {
        // 古登堡只有文字公版书，没有漫画
        if (comic) return emptyList()
        val q = if (query.isBlank()) "" else URLEncoder.encode(query, "UTF-8")
        val base = "${config.url.trimEnd('/')}/books?" +
            if (q.isEmpty()) "languages=zh&sort=popular" else "languages=zh&search=$q"
        val url = if (page <= 1) base else "$base&page=$page"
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
