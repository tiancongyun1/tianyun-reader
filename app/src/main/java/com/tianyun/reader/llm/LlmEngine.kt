package com.tianyun.reader.llm

import android.app.ActivityManager
import android.content.Context
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig

/**
 * LiteRT-LM 引擎封装：Qwen3-1.7B INT4，纯 CPU、纯离线。
 *
 * 关键设置：
 * - ThinkingConfig(enableThinking=false)：Qwen3 默认开思考链，会多花几十秒且输出无关内容；
 *   生词解释/摘要只要最终答案，直接关掉。
 * - maxOutputToken=220：限制输出长度，避免慢速设备生成几百字。
 * - 每次 ask 新建 Conversation：阅读助手是无状态问答，不留历史，防止串章污染。
 *
 * 引擎加载耗时 2-9 秒且吃内存，必须在后台线程 initialize；
 * 与 TTS 不并发（由调用方保证），避免内存叠加 OOM。
 */
object LlmEngine {

    @Volatile
    private var engine: Engine? = null

    @Volatile
    var lastError: String = ""
        private set

    val ready: Boolean get() = engine != null

    /** 当前加载的模型 id（换档后要重新 initialize） */
    @Volatile
    var loadedSpecId: String = ""
        private set

    /** 阻塞调用，后台线程执行 */
    @Synchronized
    fun initialize(context: Context): Boolean {
        val spec = LlmModelStore.readySpec(context)
        if (spec == null) {
            lastError = "模型未下载"
            return false
        }
        // 用户换档（0.6B ↔ 1.7B）后，老引擎加载的是别的文件，必须重开
        if (engine != null && loadedSpecId == spec.id) return true
        if (engine != null) close()
        val file = LlmModelStore.file(context, spec)
        return try {
            val config = EngineConfig(
                modelPath = file.absolutePath,
                backend = Backend.CPU(),
                cacheDir = context.cacheDir.absolutePath,
                // 3000 字摘要输入约 2000+ token，2048 会把输入截掉，留到 3072
                maxNumTokens = 3072
            )
            val e = Engine(config)
            e.initialize()
            engine = e
            loadedSpecId = spec.id
            lastError = ""
            true
        } catch (t: Throwable) {
            lastError = t.message ?: "模型加载失败"
            false
        }
    }

    /** 阻塞调用，后台线程执行；返回纯回答文本（thinking 走独立 channel，不会混入） */
    @Synchronized
    fun ask(prompt: String, maxTokens: Int = 220): String? {
        val e = engine ?: run {
            lastError = "模型未加载"
            return null
        }
        return try {
            val config = ConversationConfig(
                systemInstruction = com.google.ai.edge.litertlm.Contents.of(
                    "你是中文阅读助手。只回答用户问的内容，用简洁的简体中文，" +
                        "不要复述问题，不要输出思考过程，不要编造不确定的信息。"
                ),
                samplerConfig = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.2),
                maxOutputToken = maxTokens,
                thinkingConfig = ThinkingConfig(enableThinking = false)
            )
            e.createConversation(config).use { conversation ->
                val message = conversation.sendMessage(prompt)
                val text = message.toString().trim()
                if (text.isEmpty()) {
                    lastError = "模型返回空内容"
                    null
                } else {
                    lastError = ""
                    text
                }
            }
        } catch (t: Throwable) {
            lastError = t.message ?: "推理失败"
            null
        }
    }

    @Synchronized
    fun close() {
        engine?.close()
        engine = null
        loadedSpecId = ""
    }
}
