package com.tianyun.reader.data

/** 一章：标题 + 起始段落下标 */
data class Chapter(val title: String, val start: Int)

/**
 * TXT 章节识别。
 *
 * 纯本地规则，不联网：常见网文标题形如「第一章 风起」「第12章」「Chapter 3」「楔子」。
 * 参考 Legado（阅读3）的 TXT 分章规则与 sakura-read 的目录实现，只取标题行、不误认正文。
 */
object Chapters {

    private val RULES = listOf(
        Regex("^第[0-9０-９零〇一二三四五六七八九十百千万两]{1,8}[章节回卷篇部集话][\\s、:：.．·\\-]?.*$"),
        Regex("^[Cc]hapter\\s*\\d+.*$"),
        Regex("^(序章|序言|楔子|引子|前言|后记|尾声|番外|附录|终章|大结局)[\\s、:：.．]?.*$")
    )

    fun detect(paragraphs: List<String>): List<Chapter> {
        val found = ArrayList<Chapter>()
        for ((index, raw) in paragraphs.withIndex()) {
            val text = raw.trim()
            // 标题一般很短，且不会以句号结尾；太长的"第X章"多半是正文里的一句引用
            if (text.length !in 2..40) continue
            if (text.any { it == '。' || it == '，' || it == '！' || it == '？' }) continue
            if (RULES.any { it.matches(text) }) found.add(Chapter(text, index))
        }
        if (found.isEmpty()) return emptyList()

        val result = ArrayList<Chapter>()
        if (found.first().start > 0) result.add(Chapter("正文", 0))
        found.distinctBy { it.start }.sortedBy { it.start }.forEach { result.add(it) }
        return result
    }

    /** 当前段落落在第几章（返回章节下标） */
    fun indexOf(chapters: List<Chapter>, paragraph: Int): Int {
        if (chapters.isEmpty()) return -1
        var found = 0
        for (i in chapters.indices) {
            if (chapters[i].start <= paragraph) found = i else break
        }
        return found
    }
}
