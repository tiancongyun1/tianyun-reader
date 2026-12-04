package com.tianyun.reader.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 一条书签：段落下标 + 当时所属章节 + 正文预览。
 *
 * 存章节名是刻意的：章节可能因为重新解析而变动，但书签被点开时至少要告诉用户
 * "我当时加在哪一章"，不能只显示一个裸下标。
 */
data class Bookmark(
    val id: Long,
    val paragraph: Int,
    val chapter: String,
    val preview: String,
    val time: Long
)

/**
 * 本地书签存储：所有书签只写在 App 私有目录的 bookmarks.json 里。
 *
 * 和段评（CommentStore）同一套路数：完全离线、无账号、不上传，卸载即清空。
 * 用 JSON 而不是数据库，是因为一本书几十条书签，SQLite 的建表和版本迁移成本
 * 比这点数据本身还高；真要涨到上万条再换。
 */
class BookmarkStore(context: Context) {

    private val file = File(context.filesDir, "bookmarks.json")
    private var root = JSONObject()

    init {
        try {
            if (file.exists() && file.length() > 0) {
                root = JSONObject(file.readText(Charsets.UTF_8))
            }
        } catch (e: Exception) {
            root = JSONObject()
        }
    }

    private fun save() {
        try {
            file.writeText(root.toString(), Charsets.UTF_8)
        } catch (e: Exception) {
            // 写失败不影响阅读，也不能让阅读页崩掉
        }
    }

    private fun arrayFor(bookId: String): JSONArray =
        root.optJSONArray(bookId) ?: JSONArray().also { root.put(bookId, it) }

    /** 全部书签，按位置从前往后排（列表要和阅读顺序一致） */
    fun list(bookId: String): List<Bookmark> {
        val arr = arrayFor(bookId)
        val result = ArrayList<Bookmark>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            result.add(
                Bookmark(
                    id = o.optLong("id"),
                    paragraph = o.optInt("paragraph", 0),
                    chapter = o.optString("chapter"),
                    preview = o.optString("preview"),
                    time = o.optLong("time")
                )
            )
        }
        result.sortBy { it.paragraph }
        return result
    }

    /** 已经加过书签的段落下标集合，给正文列表画标记用 */
    fun marked(bookId: String): Set<Int> {
        val arr = arrayFor(bookId)
        val set = HashSet<Int>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            set.add(o.optInt("paragraph", -1))
        }
        set.remove(-1)
        return set
    }

    fun find(bookId: String, paragraph: Int): Bookmark? =
        list(bookId).firstOrNull { it.paragraph == paragraph }

    fun count(bookId: String): Int = arrayFor(bookId).length()

    /** 加书签；同一段已有书签时不重复加，返回 false 让调用方提示"已经在书签里了" */
    fun add(bookId: String, paragraph: Int, chapter: String, preview: String): Boolean {
        if (find(bookId, paragraph) != null) return false
        val now = System.currentTimeMillis()
        val item = JSONObject().apply {
            put("id", now)
            put("paragraph", paragraph)
            put("chapter", chapter)
            // 预览截断到 120 字：够在列表里认出是哪一段，又不至于把整段存两遍
            put("preview", preview.replace(Regex("\\s+"), " ").trim().take(120))
            put("time", now)
        }
        arrayFor(bookId).put(item)
        save()
        return true
    }

    /**
     * 同一个位置点第二次就取消书签（微信读书的图标是加/取消两态）。
     * 返回 true 表示现在是"已加书签"状态。
     */
    fun toggle(bookId: String, paragraph: Int, chapter: String, preview: String): Boolean {
        val existing = find(bookId, paragraph)
        if (existing != null) {
            remove(bookId, existing.id)
            return false
        }
        add(bookId, paragraph, chapter, preview)
        return true
    }

    fun remove(bookId: String, id: Long) {
        val arr = arrayFor(bookId)
        val kept = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optLong("id") != id) kept.put(o)
        }
        root.put(bookId, kept)
        save()
    }

    /** 删书时一起清掉这本书的书签 */
    fun clear(bookId: String) {
        if (root.has(bookId)) {
            root.remove(bookId)
            save()
        }
    }
}
