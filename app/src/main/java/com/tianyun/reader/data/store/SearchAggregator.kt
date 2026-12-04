package com.tianyun.reader.data.store

import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * 多源搜索聚合器：
 * - 各源**并行**发起，不再一个个排队等超时（这是之前"书城转圈很久"的主因：
 *   一个失效源要等满 10 秒，后面的源才开始）
 * - 单源总预算 8 秒，超时立即取消，不影响其他源
 * - 结果按源优先级排序、按 key 去重
 * - 全部失败时把每个源的错误汇总返回，UI 显示明确原因，不留空白页
 */
class SearchAggregator(
    private val sourceStore: BookSourceStore,
    /** 结果规范化（繁转简、去空白），由调用方注入，避免书城层依赖 Context */
    private val normalize: (StoreBook) -> StoreBook = { it }
) {

    private val pool = Executors.newFixedThreadPool(4) { r ->
        Thread(r, "store-search").apply { isDaemon = true }
    }

    fun createSource(config: BookSource): StoreSource = when (config.kind) {
        SourceKind.GUTENBERG -> GutenbergSource(config)
        SourceKind.OPDS -> OpdsSource(config)
        SourceKind.LEGADO -> LegadoSource(config)
    }

    fun search(query: String, comic: Boolean, page: Int = 1): SearchOutcome {
        val sources = sourceStore.list().filter { it.enabled }
        if (sources.isEmpty()) {
            return SearchOutcome(emptyList(), listOf(SourceResult(
                BookSource("none", "无书源", SourceKind.OPDS, ""),
                error = "没有启用的书源。请到书城右上角「源」添加。"
            )))
        }

        val started = sources.map { source ->
            source to pool.submit(Callable<List<StoreBook>> {
                createSource(source).searchPage(query, comic, page)
            })
        }

        val all = mutableListOf<StoreBook>()
        val seen = HashSet<String>()
        val results = mutableListOf<SourceResult>()
        for ((source, future) in started) {
            val outcome = await(future)
            val fresh = outcome.second.filter { seen.add(it.key) }.map(normalize)
            all.addAll(fresh)
            results.add(SourceResult(source, fresh, outcome.first))
        }
        return SearchOutcome(all, results)
    }

    /** 取结果或超时/异常原因；超时的任务直接取消，别占着线程 */
    private fun await(future: Future<List<StoreBook>>): Pair<String?, List<StoreBook>> =
        try {
            Pair<String?, List<StoreBook>>(null, future.get(8, TimeUnit.SECONDS))
        } catch (e: TimeoutException) {
            future.cancel(true)
            Pair<String?, List<StoreBook>>("超时 8 秒未返回", emptyList())
        } catch (e: Exception) {
            val cause = e.cause ?: e
            Pair<String?, List<StoreBook>>(
                cause.message?.take(100) ?: cause.javaClass.simpleName, emptyList()
            )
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
