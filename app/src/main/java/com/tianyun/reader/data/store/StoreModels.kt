package com.tianyun.reader.data.store

/** 书源类型：内置公版 / OPDS / Legado 规则源 */
enum class SourceKind {
    GUTENBERG, OPDS, LEGADO
}

/**
 * 书源配置。字段设计对齐 Legado 书源的公共子集，但不执行 JS（安全：不引入脚本引擎）。
 */
data class BookSource(
    val id: String,
    val name: String,
    val kind: SourceKind,
    val url: String,
    val priority: Int = 100,
    val enabled: Boolean = true,
    /** LEGADO 源：搜索地址模板，{{key}} 会被替换为关键词 */
    val searchUrl: String = "",
    /** LEGADO 源：JSON 规则原文（ruleSearch 等），用 org.json 解析 */
    val ruleJson: String = "",
    /** 内置源不可删除 */
    val builtin: Boolean = false
)

/** 书城书目（与书架的本地 File 区分） */
data class StoreBook(
    val key: String,
    val title: String,
    val author: String,
    val intro: String,
    val coverUrl: String,
    val downloadUrl: String,
    val format: String,
    val sourceId: String,
    val sourceName: String,
    val isComic: Boolean
)

/** 一次搜索的源执行结果：成功书目 + 失败原因 */
data class SourceResult(
    val source: BookSource,
    val books: List<StoreBook> = emptyList(),
    val error: String? = null
)
