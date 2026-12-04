package com.tianyun.reader.data.store

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.URLEncoder

/**
 * 用户自填的 Legado 书源（阅读 3.0 规则子集）。
 *
 * 安全约束（P1/P6）：
 * - 不内置任何站点域名，域名全部来自用户导入的 JSON
 * - 不执行 JS（避免恶意脚本），只支持 CSS 选择器 / JSONPath 子集 / 正则替换
 * - 下载链接必须来自源规则声明，App 只做透传 + 本地魔数校验
 */
class LegadoSource(override val config: BookSource) : StoreSource {

    private val rule: JSONObject = try {
        JSONObject(config.ruleJson.ifBlank { "{}" })
    } catch (e: Exception) {
        JSONObject()
    }

    override fun search(query: String, comic: Boolean): List<StoreBook> {
        val template = config.searchUrl
        if (template.isBlank()) return emptyList()
        val url = template.replace("{{key}}", URLEncoder.encode(query, "UTF-8"))
            .replace("{{page}}", "1")
        val body = Net.get(url)
        val searchRule = rule.optJSONObject("ruleSearch") ?: JSONObject()

        // JSON 接口优先（比 HTML 稳）
        if (body.trimStart().startsWith("{") || body.trimStart().startsWith("[")) {
            return searchJson(body, url, searchRule)
        }
        return searchHtml(body, url, searchRule)
    }

    override fun download(book: StoreBook): ByteArray = Net.download(book.downloadUrl)

    // ---------- JSONPath 子集 ----------

    private fun searchJson(body: String, url: String, r: JSONObject): List<StoreBook> {
        val root = try {
            if (body.trimStart().startsWith("[")) JSONArray(body) else JSONObject(body)
        } catch (e: Exception) {
            return emptyList()
        }
        val listRule = r.optString("bookList").jsonPath().removePrefix("$.")
        val items = jsonPath(root, listRule)
        return items.mapNotNull { item ->
            val o = item as? JSONObject ?: return@mapNotNull null
            val title = jsonText(o, r.optString("name"))
            if (title.isBlank()) return@mapNotNull null
            val author = jsonText(o, r.optString("author")).ifBlank { "佚名" }
            val intro = jsonText(o, r.optString("intro"))
            val cover = Net.abs(url, jsonText(o, r.optString("coverUrl")))
            val href = jsonText(o, r.optString("bookUrl"))
            val dl = href.ifBlank { jsonText(o, r.optString("downloadUrl")) }
            if (dl.isBlank()) return@mapNotNull null
            StoreBook(
                key = "${config.id}_${title.hashCode()}_${author.hashCode()}",
                title = title, author = author, intro = intro.ifBlank { "来自 ${config.name}" },
                coverUrl = cover, downloadUrl = Net.abs(url, dl), format = guessFormat(dl),
                sourceId = config.id, sourceName = config.name, isComic = comicFromIntro(intro, title)
            )
        }
    }

    /** 极简 JSONPath：支持 a.b / a[*].b / $.a.b */
    private fun jsonPath(root: Any, path: String): List<Any> {
        if (path.isBlank()) return listOf(root)
        var cur = listOf(root)
        for (raw in path.split('.')) {
            val seg = raw.trim().removePrefix("$")
            if (seg.isEmpty() || seg == "*") continue
            val wildcard = seg.endsWith("[*]")
            val key = seg.removeSuffix("[*]")
            val next = mutableListOf<Any>()
            for (node in cur) {
                when (node) {
                    is JSONObject -> if (node.has(key)) {
                        val v = node.opt(key)
                        if (v is JSONArray && wildcard) (0 until v.length()).forEach { next.add(v.opt(it)) }
                        else next.add(v)
                    }
                    is JSONArray -> (0 until node.length()).forEach { idx ->
                        val v = node.opt(idx)
                        if (v is JSONObject && v.has(key)) next.add(v.opt(key))
                    }
                }
            }
            cur = next
        }
        return cur
    }

    private fun jsonText(o: JSONObject, path: String): String {
        val p = path.jsonPath().removePrefix("$.")
            .removeSuffix(".text").removeSuffix("@text")
        if (p.isBlank()) return ""
        val v = jsonPath(o, p).firstOrNull() ?: return ""
        return when (v) {
            is org.json.JSONObject, is JSONArray -> ""
            else -> v.toString()
        }.applyRegex(path)
    }

    // ---------- CSS 子集 ----------

    private fun searchHtml(body: String, url: String, r: JSONObject): List<StoreBook> {
        val doc = Jsoup.parse(body, url)
        val sel = r.optString("bookList").cssSelector()
        val items = if (sel.isBlank()) doc.select("body > *").take(30) else doc.select(sel)
        return items.mapNotNull { el ->
            val title = cssText(el, r.optString("name"), "text")
            if (title.isBlank()) return@mapNotNull null
            val author = cssText(el, r.optString("author"), "text").ifBlank { "佚名" }
            val intro = cssText(el, r.optString("intro"), "text")
            val cover = cssText(el, r.optString("coverUrl"), "src")
            val link = cssText(el, r.optString("bookUrl"), "href")
            if (link.isBlank()) return@mapNotNull null
            StoreBook(
                key = "${config.id}_${title.hashCode()}_${author.hashCode()}",
                title = title, author = author, intro = intro.ifBlank { "来自 ${config.name}" },
                coverUrl = Net.abs(url, cover), downloadUrl = Net.abs(url, link),
                format = guessFormat(link), sourceId = config.id, sourceName = config.name,
                isComic = comicFromIntro(intro, title)
            )
        }
    }

    private fun cssText(el: Element, expr: String, fallbackAttr: String): String {
        if (expr.isBlank()) return ""
        val cleaned = expr.substringBefore("##").trim()
        val attr = when {
            cleaned.contains("@href") || cleaned.endsWith(".href") -> "href"
            cleaned.contains("@src") || cleaned.endsWith(".src") -> "src"
            cleaned.contains("@text") || cleaned.endsWith(".text") -> "text"
            else -> fallbackAttr
        }
        val selector = cleaned.substringBefore("@").substringBeforeLast(".text")
            .replace(Regex("^class\\."), ".").replace(Regex("^id\\."), "#").trim()
        val target = if (selector.isBlank() || selector == "text") {
            el
        } else {
            el.selectFirst(selector) ?: return ""
        }
        return (if (attr == "text") target.text() else target.attr(attr)).applyRegex(expr)
    }

    private fun String.applyRegex(expr: String): String {
        val m = Regex("""##(.+?)##(.*?)##?$""").find(expr) ?: return this
        return try {
            this.replace(Regex(m.groupValues[1]), m.groupValues[2])
        } catch (e: Exception) {
            this
        }
    }

    private fun String.jsonPath(): String = removePrefix("@json:").removePrefix("$. ")
    private fun String.cssSelector(): String = this
        .removePrefix("@css:")
        .replace(Regex("^class\\."), ".")
        .replace(Regex("^id\\."), "#")
        .replace(Regex("^tag\\."), "")

    private fun guessFormat(url: String): String = when {
        url.contains(".epub", ignoreCase = true) -> "epub"
        url.contains(".pdf", ignoreCase = true) -> "pdf"
        url.contains(".cbz", ignoreCase = true) || url.contains(".zip", ignoreCase = true) -> "cbz"
        else -> "txt"
    }

    private fun comicFromIntro(intro: String, title: String): Boolean =
        listOf("漫画", "条漫", "comic", "manga").any {
            intro.contains(it, ignoreCase = true) || title.contains(it, ignoreCase = true)
        }
}
