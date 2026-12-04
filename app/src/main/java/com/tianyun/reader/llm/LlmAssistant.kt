package com.tianyun.reader.llm

import android.content.Context
import java.util.concurrent.Executors

/**
 * 阅读辅助业务层：生词解释（本地词库优先）+ 章节摘要。
 *
 * 设计原则（用户铁律：不做假功能）：
 * - 本地词库命中 → 秒出、零幻觉，标注「本地词库」
 * - 未命中 → 端侧模型生成，明确标注「AI 生成，仅供参考」
 * - 模型未下载/未就绪 → 给出明确提示，不假装能解释
 */
object LlmAssistant {

    data class Explanation(
        val word: String,
        val text: String,
        val fromAi: Boolean,
        val error: Boolean = false
    )

    data class SummaryResult(
        val text: String?,
        val error: String = ""
    )

    private val executor = Executors.newSingleThreadExecutor { Thread(it, "tianyun-llm").apply { isDaemon = true } }

    /** 先查本地词库（主线程可查），未命中再走异步模型 */
    fun explainLocal(word: String): Explanation? =
        LocalDictionary.lookup(word)?.let { Explanation(word, it, false) }

    fun explainAsync(
        context: Context,
        word: String,
        callback: (Explanation) -> Unit
    ) {
        explainLocal(word)?.let { callback(it); return }
        executor.execute {
            if (!LlmEngine.ready && !LlmEngine.initialize(context)) {
                callback(Explanation(word, "本地词库未收录，且端侧模型未就绪：${LlmEngine.lastError}。请点上方「下载模型」后再试。", true, error = true))
                return@execute
            }
            val prompt = "请解释中文词语「$word」的意思，60字以内，只给释义，不要客套话，不要举例。如果不确定，直接说「不确定」。"
            val answer = LlmEngine.ask(prompt, maxTokens = 120)
            callback(
                Explanation(
                    word,
                    if (answer.isNullOrEmpty()) "解释失败：${LlmEngine.lastError}" else answer,
                    true,
                    error = answer.isNullOrEmpty()
                )
            )
        }
    }

    /** 章节摘要：截取前 3000 字，控制首字延迟；结果异步回调 */
    fun summarizeAsync(context: Context, chapterText: String, callback: (SummaryResult) -> Unit) {
        val content = chapterText.trim().take(3000)
        if (content.length < 40) {
            callback(SummaryResult(null, "本章内容太短，无需摘要"))
            return
        }
        executor.execute {
            if (!LlmEngine.ready && !LlmEngine.initialize(context)) {
                callback(SummaryResult(null, "端侧模型未就绪：${LlmEngine.lastError}"))
                return@execute
            }
            val prompt = "请用150字以内总结下面这段小说的内容，只输出摘要本身，不要加标题和客套话：\n\n$content"
            val answer = LlmEngine.ask(prompt, maxTokens = 300)
            if (answer.isNullOrEmpty()) {
                callback(SummaryResult(null, "摘要失败：${LlmEngine.lastError}"))
            } else {
                callback(SummaryResult(answer))
            }
        }
    }

    fun shutdown() {
        executor.shutdownNow()
        LlmEngine.close()
    }
}
