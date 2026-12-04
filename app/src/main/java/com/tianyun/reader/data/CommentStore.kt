package com.tianyun.reader.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 本地段评存储：所有评论只写在 App 私有目录的 comments.json 里。
 * 完全离线，不联网、不上传、无账号。卸载 App 即清空。
 */
data class ParagraphComment(
    val id: Long,
    val paragraph: Int,
    val text: String,
    val time: Long
)

class CommentStore(context: Context) {

    private val file = File(context.filesDir, "comments.json")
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
            // 存储失败时静默，不影响阅读
        }
    }

    private fun arrayFor(bookId: String): JSONArray =
        root.optJSONArray(bookId) ?: JSONArray().also { root.put(bookId, it) }

    fun add(bookId: String, paragraph: Int, text: String) {
        val now = System.currentTimeMillis()
        val item = JSONObject().apply {
            put("id", now)
            put("paragraph", paragraph)
            put("text", text)
            put("time", now)
        }
        arrayFor(bookId).put(item)
        save()
    }

    fun list(bookId: String, paragraph: Int): List<ParagraphComment> {
        val arr = arrayFor(bookId)
        val result = mutableListOf<ParagraphComment>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optInt("paragraph", -1) == paragraph) {
                result.add(
                    ParagraphComment(
                        id = o.optLong("id"),
                        paragraph = paragraph,
                        text = o.optString("text"),
                        time = o.optLong("time")
                    )
                )
            }
        }
        return result
    }

    /** 删除一条段评 */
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

    /** 删书时清掉这本书的全部段评 */
    fun clear(bookId: String) {
        root.remove(bookId)
        save()
    }

    /** 返回每段的评论数，用于渲染气泡 */
    fun counts(bookId: String): Map<Int, Int> {
        val arr = arrayFor(bookId)
        val map = mutableMapOf<Int, Int>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val p = o.optInt("paragraph", -1)
            if (p >= 0) map[p] = (map[p] ?: 0) + 1
        }
        return map
    }
}
