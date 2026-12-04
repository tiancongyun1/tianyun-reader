package com.tianyun.reader.data.store

/**
 * 多源搜索聚合器：
 * - 按用户设定的优先级逐个尝试（内置源在前）
 * - 单个源失败（超时/HTTP 错误/解析异常）不影响其他源，自动切下一个
 * - 全部失败时把每个源的错误汇总返回，UI 显示明确原因，不留空白页
 * - 结果按 key 去重，先到优先（高优先级源的书排在前面）
 */
class SearchAggregator(private val sourceStore: BookSourceStore) {

    fun createSource(config: BookSource): StoreSource = when (config.kind) {
        SourceKind.GUTENBERG -> GutenbergSource(config)
        SourceKind.OPDS -> OpdsSource(config)
        SourceKind.LEGADO -> LegadoSource(config)
    }

    fun search(query: String, comic: Boolean): SearchOutcome {
        val sources = sourceStore.list().filter { it.enabled }
        if (sources.isEmpty()) {
            return SearchOutcome(emptyList(), listOf(SourceResult(
                BookSource("none", "无书源", SourceKind.OPDS, ""),
                error = "没有启用的书源。请到书城右上角「源」添加。"
            )))
        }
        val all = mutableListOf<StoreBook>()
        val seen = HashSet<String>()
        val results = mutableListOf<SourceResult>()
        for (source in sources) {
            try {
                val books = createSource(source).search(query, comic)
                val fresh = books.filter { seen.add(it.key) }
                all.addAll(fresh)
                results.add(SourceResult(source, fresh))
            } catch (e: Exception) {
                results.add(SourceResult(source, error = e.message?.take(120) ?: e.javaClass.simpleName))
            }
        }
        return SearchOutcome(all, results)
    }

    fun download(book: StoreBook): ByteArray {
        val source = sourceStore.list().firstOrNull { it.id == book.sourceId }
            ?: throw IllegalStateException("书源已删除，无法下载")
        return createSource(source).download(book)
    }
}

data class SearchOutcome(
    val books: List<StoreBook>,
    val results: List<SourceResult>
) {
    val hasError: Boolean get() = results.any { it.error != null }
    val errorSummary: String get() = results.filter { it.error != null }
        .joinToString("\n") { "· ${it.source.name}：${it.error}" }
}
