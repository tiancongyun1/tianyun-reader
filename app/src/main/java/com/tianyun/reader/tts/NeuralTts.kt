package com.tianyun.reader.tts

import android.content.Context
import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File

/**
 * 内置的离线音色。
 *
 * 底层是 VITS 模型（Piper 格式的 VITS，22.05kHz）——sherpa-onnx 官方文档里
 * 这类模型就叫 "VITS Piper"，加载走 OfflineTtsVitsModelConfig。
 * 完全离线、不联网、不依赖系统语音引擎。
 *
 * 目前是两套真实模型（男声/女声）。更多音色不做"调音调假装出来的假音色"，
 * 阶段 5 用按需下载的真实语音包实现（见 docs/DESIGN.md M5）。
 */
enum class Voice(
    val key: String,
    val model: String,
    val label: String,
    val hint: String
) {
    CHAOWEN("chaowen", "chaowen", "超文 · 男声", "沉稳，适合正文"),
    XIAOYA("xiaoya", "xiaoya", "小雅 · 女声", "柔和，适合正文")
}

/**
 * 神经网络语音引擎（sherpa-onnx + VITS）。
 *
 * 模型放在 assets/tts 下（构建时由 CI 下载，不进仓库），首次启动释放到
 * filesDir/tts 再按绝对路径加载 —— onnx 文件直接从 assets 读会额外占一份内存。
 */
object NeuralTts {

    private const val STAMP = "installed_v2"
    private val engines = HashMap<String, OfflineTts>()

    @Volatile
    var lastError: String = ""
        private set

    fun rootDir(context: Context): File = File(context.filesDir, "tts")

    fun voiceDir(context: Context, voice: Voice): File = File(rootDir(context), voice.model)

    /** 首次启动把模型从 assets 释放到私有目录；已释放过则直接返回 */
    fun install(context: Context): Boolean {
        val root = rootDir(context)
        val stamp = File(root, STAMP)
        if (stamp.exists() && modelsPresent(context)) return true
        return try {
            root.deleteRecursively()
            root.mkdirs()
            copyAssetDir(context.assets, "tts", root)
            val ok = modelsPresent(context)
            if (ok) {
                stamp.writeText("ok")
            } else {
                lastError = "内置语音模型缺失（构建时未打包）"
            }
            ok
        } catch (e: Throwable) {
            lastError = "语音模型安装失败：${e.message}"
            false
        }
    }

    private fun modelsPresent(context: Context): Boolean =
        Voice.values().map { it.model }.distinct().all {
            File(rootDir(context), it).let { dir -> File(dir, "model.onnx").length() > 512 * 1024 }
        }

    /** 懒加载并复用引擎；加载失败返回 null（错误原因在 lastError） */
    @Synchronized
    fun engine(context: Context, voice: Voice): OfflineTts? {
        engines[voice.model]?.let { return it }
        val dir = voiceDir(context, voice)
        val model = File(dir, "model.onnx")
        if (!model.exists()) {
            lastError = "缺少语音模型：${voice.label}"
            return null
        }
        return try {
            val tokens = File(dir, "tokens.txt")
            val lexicon = File(dir, "lexicon.txt")
            // 中文模型用 FST 规则做文本归一化：数字、日期、电话、多音字，
            // 不加这几个 fst 会出现"2024 年读成一串数字"的情况
            val ruleFsts = listOf("date.fst", "number.fst", "phone.fst")
                .map { File(dir, it) }
                .filter { it.exists() }
                .joinToString(",") { it.absolutePath }

            val config = OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(
                        model = model.absolutePath,
                        tokens = tokens.absolutePath,
                        lexicon = if (lexicon.exists()) lexicon.absolutePath else "",
                        dataDir = "",
                        noiseScale = 0.667f,
                        noiseScaleW = 0.8f,
                        lengthScale = 1.0f
                    ),
                    numThreads = 2,
                    debug = false,
                    provider = "cpu"
                ),
                ruleFsts = ruleFsts,
                maxNumSentences = 1,
                silenceScale = 0.2f
            )
            OfflineTts(null, config).also {
                engines[voice.model] = it
                lastError = ""
            }
        } catch (e: Throwable) {
            lastError = "语音引擎加载失败：${e.message ?: e.javaClass.simpleName}"
            null
        }
    }

    /** 预加载两个音色，避免第一句要等模型加载 */
    fun warmUp(context: Context) {
        Voice.values().forEach { engine(context, it) }
    }

    fun release() {
        engines.values.forEach { runCatching { it.release() } }
        engines.clear()
    }

    private fun copyAssetDir(am: AssetManager, src: String, dst: File) {
        val children = am.list(src) ?: return
        if (children.isEmpty()) {
            dst.parentFile?.mkdirs()
            am.open(src).use { input -> dst.outputStream().use { output -> input.copyTo(output) } }
            return
        }
        dst.mkdirs()
        for (child in children) copyAssetDir(am, "$src/$child", File(dst, child))
    }
}
