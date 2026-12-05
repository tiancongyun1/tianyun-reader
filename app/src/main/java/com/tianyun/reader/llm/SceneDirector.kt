package com.tianyun.reader.llm

import android.content.Context
import java.util.concurrent.Executors

/**
 * AI 场景导演：让端侧模型读一段正文，判定「这段是什么场景、对白是谁在说」，
 * 再把结论交给听书去换音色、换背景音。
 *
 * 这才是端侧模型在阅读器里的正经用途——不是聊闲天，而是把"平铺直叙的机器朗读"
 * 变成"能分出战场/雨夜、能分出男声女声"的朗读。
 *
 * 与关键词规则的分工（诚实边界）：
 * - 模型没下载 / 分析失败 → 继续用 AmbiencePlayer 的关键词规则，界面如实说明
 * - 模型分析成功 → 用模型结论覆盖关键词，逐段生效
 * - 模型只判"场景类别 + 说话人性别"这两件低风险的事，不定角色名、不猜情绪，
 *   因为 0.6B 判不准人物关系，硬编会更假
 *
 * 输出格式被压到极短（每段一行、共 2 个字母），是为了在 CPU 上每次只生成
 * 十几个 token：一次批 8 段，约 5-10 秒，一章 40 段约半分钟。
 */
object SceneDirector {

    /** index 是 paragraphs 里的绝对下标 */
    data class Plan(
        val from: Int,
        val to: Int,
        val scenes: Map<Int, String>,     // index -> battle/market/rain/wind/none
        val genders: Map<Int, Char>,      // index -> 'm' / 'f'
        val roles: Map<Int, String>,      // index -> 角色名（批内一致、跨批沿用）
        val batches: Int,
        val seconds: Int
    ) {
        val sceneCount: Int get() = scenes.count { it.value != "none" }
        val maleCount: Int get() = genders.count { it.value == 'm' }
        val femaleCount: Int get() = genders.count { it.value == 'f' }
        val roleCount: Int get() = roles.values.distinct().count { it.isNotEmpty() }
    }

    private const val BATCH = 8
    private const val MAX_PARAGRAPHS = 48

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "tianyun-scene").apply { isDaemon = true }
    }

    private val lineRegex = Regex(
        """(\d{1,2})\s*[.、,:：]?\s*([bmrnuw])\s*([mfu\-])(?:\s+([^\s\d]{1,6}))?""",
        RegexOption.IGNORE_CASE
    )

    /**
     * 分析 [from, from+count) 区间（最多 48 段）。
     * onProgress(已完成批次, 总批次)，onDone(plan 或 null, 说明文字)。
     */
    fun analyze(
        context: Context,
        paragraphs: List<String>,
        from: Int,
        count: Int = 40,
        onProgress: (Int, Int) -> Unit = { _, _ -> },
        onDone: (Plan?, String) -> Unit
    ) {
        if (paragraphs.isEmpty()) {
            onDone(null, "这本书还没有正文")
            return
        }
        val start = from.coerceIn(0, paragraphs.lastIndex)
        val end = (start + count.coerceAtMost(MAX_PARAGRAPHS)).coerceAtMost(paragraphs.size)
        val targets = (start until end).filter { paragraphs[it].trim().length >= 6 }
        if (targets.isEmpty()) {
            onDone(null, "这一段没有可分析的正文")
            return
        }

        executor.execute {
            if (!LlmEngine.ready && !LlmEngine.initialize(context)) {
                onDone(null, "端侧模型未就绪：${LlmEngine.lastError}。请在上方下载模型后再试。")
                return@execute
            }
            val startedAt = System.currentTimeMillis()
            val scenes = LinkedHashMap<Int, String>()
            val genders = LinkedHashMap<Int, Char>()
            val roles = LinkedHashMap<Int, String>()
            // 跨批沿用：上一批认出的角色写进下一批提示词，避免同一个人在不同批次换名字
            val known = LinkedHashMap<String, Char>()
            val batches = targets.chunked(BATCH)
            var parsedBatches = 0
            batches.forEachIndexed { batchIndex, batch ->
                onProgress(batchIndex, batches.size)
                val prompt = buildPrompt(batch.map { paragraphs[it] }, known)
                // 8 行输出约 30 token，给 96 留余量又不至于让模型啰嗦
                val answer = LlmEngine.ask(prompt, maxTokens = 96) ?: return@forEachIndexed
                val hits = parse(answer, batch.size)
                if (hits.isNotEmpty()) {
                    parsedBatches++
                    hits.forEach { (local, hit) ->
                        val absolute = batch[local]
                        scenes[absolute] = hit.first
                        if (hit.second == 'm' || hit.second == 'f') genders[absolute] = hit.second
                        if (hit.third.isNotEmpty()) {
                            roles[absolute] = hit.third
                            if (hit.second == 'm' || hit.second == 'f') known[hit.third] = hit.second
                        }
                    }
                }
            }
            val seconds = ((System.currentTimeMillis() - startedAt) / 1000).toInt()
            if (parsedBatches == 0) {
                onDone(null, "模型这次没按格式回答，已保持原有的关键词场景与默认音色（${LlmEngine.lastError}）")
                return@execute
            }
            // 一半以上批次都没解析出来，说明模型在胡说，宁可不生效
            if (parsedBatches * 2 < batches.size) {
                onDone(null, "模型回答格式不稳定（${parsedBatches}/${batches.size} 批可用），已放弃应用，避免乱换音色")
                return@execute
            }
            onDone(
                Plan(
                    from = targets.first(),
                    to = targets.last(),
                    scenes = scenes,
                    genders = genders,
                    roles = roles,
                    batches = batches.size,
                    seconds = seconds
                ),
                ""
            )
        }
    }

    private fun buildPrompt(paragraphs: List<String>, known: Map<String, Char>): String = buildString {
        append("判断下面这部小说的连续段落。每段输出一行：「序号 场景 性别 角色」。\n")
        append("场景：b=打斗或枪战，m=集市，r=下雨，w=刮风，n=其他。\n")
        append("性别：有引号对白时写 m（男）或 f（女），没有对白或看不出写 u。\n")
        append("角色：有对白写一个不超过4个字的角色名或身份（如 林动/掌柜/青檀）；")
        append("「他/她/那人」等指代要沿用上文的角色名，不要新编；看不出写 -。\n")
        if (known.isNotEmpty()) {
            append("已认出的角色，请沿用名字和性别：")
            append(known.entries.joinToString("、") { "${it.key}(${if (it.value == 'f') "女" else "男"})" })
            append('\n')
        }
        append("只输出这些行，不要解释，不要写别的字。示例：\n1 n u -\n2 b f 青檀\n\n")
        paragraphs.forEachIndexed { i, text ->
            append(i + 1).append(". ").append(text.trim().take(160)).append('\n')
        }
    }

    /** 解析模型输出；返回 本地序号(0-based) -> (场景, 性别, 角色名) */
    private fun parse(answer: String, size: Int): Map<Int, Triple<String, Char, String>> {
        val out = LinkedHashMap<Int, Triple<String, Char, String>>()
        lineRegex.findAll(answer).forEach { m ->
            val n = m.groupValues[1].toIntOrNull() ?: return@forEach
            if (n !in 1..size) return@forEach
            val scene = when (m.groupValues[2].lowercase()) {
                "b" -> "battle"
                "m" -> "market"
                "r" -> "rain"
                "w" -> "wind"
                else -> "none"
            }
            val gender = m.groupValues[3].lowercase().firstOrNull() ?: 'u'
            val role = m.groupValues.getOrNull(4)?.trim()?.trim('。', '，', '、') ?: ""
            out[n - 1] = Triple(scene, gender, if (role == "-") "" else role)
        }
        return out
    }

    fun shutdown() {
        executor.shutdownNow()
    }
}
