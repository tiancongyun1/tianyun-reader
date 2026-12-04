package com.tianyun.reader.data.store

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 书城结果本地缓存：进书城先显示上次的列表，再后台刷新。
 *
 * 为什么必须缓存：古登堡接口在境外，弱网下一次要 3-10 秒，
 * 每次点「书城」都对着转圈等，体验很差；而公版书目一周都不会变。
 * 这里只缓存书目元数据（不含正文），一般几十 KB。
 */
class StoreCache(context: Context) {

    private val dir = File(context.cacheDir, "store_cache")

    fun load(query: String, comic: Boolean, page: Int = 1): List<StoreBook>? {
        val f = file(query, comic, page)
        if (!f.exists()) return null
        // 超过 7 天的缓存不再展示（价格/上架状态会变，虽然公版书很少变）
        if (System.currentTimeMillis() - f.lastModified() > 7L * 24 * 3600 * 1000) return null
        return try {
            val arr = JSONArray(f.readText())
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                StoreBook(
                    key = o.optString("key"),
                    title = o.optString("title"),
                    author = o.optString("author"),
                    intro = o.optString("intro"),
                    coverUrl = o.optString("cover"),
                    downloadUrl = o.optString("downloadUrl"),
                    format = o.optString("format"),
                    sourceId = o.optString("sourceId"),
                    sourceName = o.optString("sourceName"),
                    isComic = o.optBoolean("comic")
                )
            }.takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            null
        }
    }

    fun save(query: String, comic: Boolean, page: Int, books: List<StoreBook>) {
        if (books.isEmpty()) return
        try {
            dir.mkdirs()
            val arr = JSONArray()
            books.forEach { b ->
                arr.put(JSONObject().apply {
                    put("key", b.key)
                    put("title", b.title)
                    put("author", b.author)
                    put("intro", b.intro)
                    put("cover", b.coverUrl)
                    put("downloadUrl", b.downloadUrl)
                    put("format", b.format)
                    put("sourceId", b.sourceId)
                    put("sourceName", b.sourceName)
                    put("comic", b.isComic)
                })
            }
            file(query, comic, page).writeText(arr.toString())
        } catch (_: Exception) {
        }
    }

    fun clear() {
        runCatching { dir.deleteRecursively() }
    }

    private fun file(query: String, comic: Boolean, page: Int): File {
        val key = "${query.trim().lowercase()}|${comic}|$page".hashCode().toLong().and(0xFFFFFFFFL).toString(16)
        return File(dir, "s_$key.json")
    }
}
