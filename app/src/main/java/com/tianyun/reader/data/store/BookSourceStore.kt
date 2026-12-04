package com.tianyun.reader.data.store

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 书源持久化（SharedPreferences + JSON 数组）。
 * 内置源固定排在前面：古登堡公版书城（Gutendex API）+ 文渊阁 OPDS。
 * 用户自填源一律显式导入/添加，App 不内置任何第三方站点域名。
 */
class BookSourceStore(context: Context) {

    private val prefs = context.getSharedPreferences("store_sources", Context.MODE_PRIVATE)

    fun list(): List<BookSource> = builtins() + loadCustom().sortedBy { it.priority }

    fun custom(): List<BookSource> = loadCustom().sortedBy { it.priority }

    fun add(source: BookSource) {
        val list = loadCustom().toMutableList()
        list.removeAll { it.id == source.id }
        list.add(source)
        save(list)
    }

    fun addAll(sources: List<BookSource>) {
        val map = LinkedHashMap<String, BookSource>()
        loadCustom().forEach { map[it.id] = it }
        sources.forEach { map[it.id] = it }
        save(map.values.toList())
    }

    fun remove(id: String) {
        save(loadCustom().filterNot { it.id == id })
    }

    fun setEnabled(id: String, enabled: Boolean) {
        save(loadCustom().map { if (it.id == id) it.copy(enabled = enabled) else it })
    }

    fun setPriority(id: String, priority: Int) {
        save(loadCustom().map { if (it.id == id) it.copy(priority = priority) else it })
    }

    fun moveUp(id: String) = shiftPriority(id, -1)

    fun moveDown(id: String) = shiftPriority(id, 1)

    private fun shiftPriority(id: String, delta: Int) {
        val list = loadCustom().sortedBy { it.priority }.toMutableList()
        val i = list.indexOfFirst { it.id == id }
        val j = i + delta
        if (i < 0 || j !in list.indices) return
        val a = list[i]
        list[i] = a.copy(priority = j)
        list[j] = list[j].copy(priority = i)
        save(list)
    }

    private fun loadCustom(): List<BookSource> {
        val raw = prefs.getString(KEY, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i -> fromJson(arr.getJSONObject(i)) }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private fun save(list: List<BookSource>) {
        val arr = JSONArray()
        list.forEach { arr.put(toJson(it)) }
        prefs.edit().putString(KEY, arr.toString()).apply()
    }

    private fun toJson(s: BookSource) = JSONObject().apply {
        put("id", s.id)
        put("name", s.name)
        put("kind", s.kind.name)
        put("url", s.url)
        put("priority", s.priority)
        put("enabled", s.enabled)
        put("searchUrl", s.searchUrl)
        put("ruleJson", s.ruleJson)
    }

    private fun fromJson(o: JSONObject): BookSource? = try {
        BookSource(
            id = o.optString("id"),
            name = o.optString("name"),
            kind = runCatching { SourceKind.valueOf(o.optString("kind")) }
                .getOrDefault(SourceKind.OPDS),
            url = o.optString("url"),
            priority = o.optInt("priority", 100),
            enabled = o.optBoolean("enabled", true),
            searchUrl = o.optString("searchUrl"),
            ruleJson = o.optString("ruleJson")
        ).takeIf { it.id.isNotBlank() && it.name.isNotBlank() }
    } catch (e: Exception) {
        null
    }

    companion object {
        private const val KEY = "sources_v1"

        /** 内置公版源，全部是明确授权/公有领域，不含任何第三方小说站 */
        fun builtins(): List<BookSource> = listOf(
            BookSource(
                id = "builtin_gutenberg",
                name = "古登堡 · 公版中文书",
                kind = SourceKind.GUTENBERG,
                url = "https://gutendex.com",
                priority = 0,
                builtin = true
            ),
            BookSource(
                id = "builtin_wenyuan",
                name = "文渊阁 · 中文公版 OPDS",
                kind = SourceKind.OPDS,
                url = "https://wenyuange.org/opds/",
                priority = 1,
                builtin = true
            )
        )
    }
}
