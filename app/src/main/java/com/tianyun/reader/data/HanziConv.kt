package com.tianyun.reader.data

import android.content.Context

/**
 * 繁体 → 简体转换（离线，字级 + 词组优先）。
 *
 * 数据：OpenCC 的 TSCharacters / TSPhrases（Apache-2.0），构建期整理成
 * assets/han/ts.txt（3220 个字）与 ts.txt（364 个词组），随包发布，约 60KB。
 *
 * 为什么不用系统 ICU：Android 自带的 Transliterator 数据被裁过，中文繁简不被保证，
 * 不同 ROM 结果还不一样；自带表才是确定行为。
 *
 * 为什么词组要优先：字级映射分不清「乾隆」和「乾燥」、「藉口」和「狼藉」，
 * OpenCC 的词组表就是为这些歧义准备的，先查词组再查单字。
 */
object HanziConv {

    private const val MAX_PHRASE = 6

    @Volatile
    private var table: IntArray? = null

    /** 简 → 繁（只用于把搜索词换成繁体，去古登堡这类繁体库里搜） */
    @Volatile
    private var reverse: IntArray? = null

    @Volatile
    private var phrases: Map<Char, List<Pair<String, String>>> = emptyMap()

    @Volatile
    private var loaded = false

    fun warm(context: Context) {
        ensure(context)
    }

    private fun ensure(context: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            val chars = loadTable(context, "han/ts.txt")
            val reversed = loadTable(context, "han/st.txt")
            val map = HashMap<Char, MutableList<Pair<String, String>>>()
            runCatching {
                context.assets.open("han/tsp.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.forEach { line ->
                        val tab = line.indexOf('\t')
                        if (tab >= 2) {
                            val key = line.substring(0, tab)
                            val value = line.substring(tab + 1)
                            if (key.length in 2..MAX_PHRASE && key != value) {
                                map.getOrPut(key[0]) { mutableListOf() }.add(key to value)
                            }
                        }
                    }
                }
            }
            map.values.forEach { list -> list.sortByDescending { it.first.length } }
            table = chars
            reverse = reversed
            phrases = map
            loaded = true
        }
    }

    private fun loadTable(context: Context, asset: String): IntArray {
        val table = IntArray(0x10000)
        runCatching {
            context.assets.open(asset).bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.forEach { line ->
                    val tab = line.indexOf('\t')
                    if (tab == 1 && line.length > 2) {
                        table[line[0].code] = line[2].code
                    }
                }
            }
        }
        return table
    }

    /**
     * 简 → 繁，只用于搜索：古登堡这类公版库的书名是繁体，
     * 用户敲「西游记」直接搜是搜不到的，换成「西遊記」才命中。
     * 这是字级映射，不求精确（繁简本来就多对一），能搜到就行。
     */
    fun toTraditional(context: Context, text: String): String {
        if (text.isEmpty()) return text
        ensure(context)
        val table = reverse ?: return text
        val sb = StringBuilder(text.length)
        for (ch in text) {
            val mapped = if (ch.code < 0x10000) table[ch.code] else 0
            sb.append(if (mapped != 0) mapped.toChar() else ch)
        }
        return sb.toString()
    }

    /** 有繁体才转；纯简体文本会被原样返回（不重建字符串） */
    fun toSimplified(context: Context, text: String): String {
        if (text.isEmpty()) return text
        ensure(context)
        val table = table ?: return text
        val sb = StringBuilder(text.length)
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            val group = phrases[ch]
            if (group != null) {
                var hit = false
                for ((key, value) in group) {
                    if (text.startsWith(key, i)) {
                        sb.append(value)
                        i += key.length
                        hit = true
                        break
                    }
                }
                if (hit) continue
            }
            if (ch.code < 0x10000) {
                val mapped = table[ch.code]
                sb.append(if (mapped != 0) mapped.toChar() else ch)
            } else {
                sb.append(ch)
            }
            i++
        }
        return sb.toString()
    }

    /** 书架/书城标题这种短串也走一遍，避免「西遊記」和「西游记」两种写法混在一起 */
    fun simple(context: Context, text: String): String =
        if (text.isEmpty()) text else toSimplified(context, text)
}
