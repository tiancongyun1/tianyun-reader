package com.tianyun.reader.data

import android.content.Context
import org.json.JSONObject
import java.io.File

/**
 * 书库元数据：最近阅读时间（用于书架「最近阅读」排序）。
 * 导入时间直接用文件 lastModified，不重复存。
 */
class BookMetaStore(context: Context) {

    private val file = File(context.filesDir, "book_meta.json")

    private fun load(): JSONObject = try {
        if (file.exists()) JSONObject(file.readText()) else JSONObject()
    } catch (e: Exception) {
        JSONObject()
    }

    private fun save(obj: JSONObject) {
        runCatching { file.writeText(obj.toString()) }
    }

    /** 打开书时调用（阅读页/漫画页 onCreate） */
    fun touchRead(bookId: String) {
        val obj = load()
        val meta = obj.optJSONObject(bookId) ?: JSONObject()
        meta.put("lastRead", System.currentTimeMillis())
        obj.put(bookId, meta)
        save(obj)
    }

    fun lastRead(bookId: String): Long =
        load().optJSONObject(bookId)?.optLong("lastRead", 0L) ?: 0L

    /** 删书时清理 */
    fun forget(bookId: String) {
        val obj = load()
        obj.remove(bookId)
        save(obj)
    }
}
