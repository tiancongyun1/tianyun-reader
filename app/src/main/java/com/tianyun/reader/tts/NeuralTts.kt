package com.tianyun.reader.tts

import android.content.Context
import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File

/**
 * 神经网络语音引擎（sherpa-onnx + VITS）。
 *
 * 两类模型：
 * - 内置音色（chaowen/xiaoya）：随包发布，CI 下载后放 assets/tts，首次启动释放到
 *   filesDir/tts —— onnx 文件直接从 assets 读会额外占一份内存
 * - AIShell3 语音包：用户按需下载到 filesDir/tts/aishell3，一个模型 174 个说话人
 *
 * 引擎按 model 名缓存：AIShell3 所有音色共用一个引擎，sid 在 generate 时传入。
 */
object NeuralTts {

    private const val STAMP = "installed_v2"
    /** 随 APK 内置的 174 音色包：单独一个戳，老用户升级后只多拷 31MB，不重拷基础模型 */
    private const val PACK_STAMP = "aishell3_bundled_v1"
    private val engines = HashMap<String, OfflineTts>()

    @Volatile
    var lastError: String = ""
        private set

    fun rootDir(context: Context): File = File(context.filesDir, "tts")

    fun voiceDir(context: Context, voice: Voice): File = File(rootDir(context), voice.model)

    /** 随包音色：资源在就释放到私有目录；已经完整则零成本返回 */
    fun installBundledVoicePack(context: Context): Boolean {
        if (voicePackReady(context)) return true
        if (context.assets.list("tts/aishell3")?.contains("model.onnx") != true) return false
        val stamp = File(rootDir(context), PACK_STAMP)
        if (!stamp.exists()) {
            runCatching {
                copyAssetDir(context.assets, "tts/aishell3", File(rootDir(context), "aishell3"))
                stamp.writeText("ok")
            }
        }
        return voicePackReady(context)
    }

    /** 首次启动把内置模型从 assets 释放到私有目录；已释放过则直接返回 */
    fun install(context: Context): Boolean {
        // 老版本升级时基础模型已在，但新增的随包音色还没落地，所以先试一次（失败不影响主流程）
        runCatching { installBundledVoicePack(context) }
        val root = rootDir(context)
        val stamp = File(root, STAMP)
        // 已经完整就什么都不做（第二次进听书不会被 65MB 拷贝拖慢）
        if (builtInPresent(context)) {
            if (!stamp.exists()) runCatching { stamp.writeText("ok") }
            return true
        }
        return try {
            root.mkdirs()
            copyAssetDir(context.assets, "tts", root)
            // 拷完还是缺：多半是上一次解压被系统杀掉留下半成品，清空重来一次
            if (!builtInPresent(context)) {
                root.deleteRecursively()
                root.mkdirs()
                copyAssetDir(context.assets, "tts", root)
            }
            val ok = builtInPresent(context)
            if (ok) {
                stamp.writeText("ok")
                lastError = ""
            } else {
                val missing = missingModel(context)
                lastError = if (missing.isEmpty()) {
                    "内置语音模型解压失败：文件不完整，可卸载重装一次"
                } else {
                    "内置语音模型解压失败：缺 $missing/model.onnx。可卸载重装一次"
                }
            }
            ok
        } catch (e: Throwable) {
            lastError = "语音模型安装失败：${e.message ?: e.javaClass.simpleName}"
            false
        }
    }

    /** 哪个内置音色的 model.onnx 还没落地（用于给出可执行的错误提示） */
    private fun missingModel(context: Context): String =
        Voice.BUILT_IN.map { it.model }.distinct().firstOrNull {
            File(File(rootDir(context), it), "model.onnx").length() <= 512 * 1024
        } ?: ""

    private fun builtInPresent(context: Context): Boolean =
        Voice.BUILT_IN.map { it.model }.distinct().all {
            File(rootDir(context), it).let { dir -> File(dir, "model.onnx").length() > 512 * 1024 }
        }

    /** AIShell3 语音包是否已下载完整 */
    fun voicePackReady(context: Context): Boolean =
        File(rootDir(context), "aishell3").let { dir ->
            File(dir, "model.onnx").length() > 10 * 1024 * 1024 &&
                File(dir, "speakers.txt").exists()
        }

    /** 懒加载并复用引擎；加载失败返回 null（错误原因在 lastError） */
    @Synchronized
    fun engine(context: Context, voice: Voice): OfflineTts? {
        engines[voice.model]?.let { return it }
        val dir = voiceDir(context, voice)
        val model = File(dir, "model.onnx")
        if (!model.exists()) {
            lastError = if (voice.builtIn) "缺少语音模型：${voice.label}" else "语音包未下载，请先在设置里下载"
            return null
        }
        return try {
            val tokens = File(dir, "tokens.txt")
            val lexicon = File(dir, "lexicon.txt")
            // 中文模型靠 lexicon + FST 规则做文本归一化（数字/日期/电话/多音字），
            // 不需要 espeak-ng-data。AIShell3 多一个 new_heteronym.fst，存在就带上。
            val ruleFsts = listOf("date.fst", "number.fst", "phone.fst", "new_heteronym.fst")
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

    /** 预加载内置音色，避免第一句要等模型加载 */
    fun warmUp(context: Context) {
        Voice.BUILT_IN.forEach { engine(context, it) }
    }

    /** 语音包下载/删除后调用：卸载对应引擎，下次用时会重新加载新文件 */
    fun invalidate(model: String) {
        engines.remove(model)?.let { runCatching { it.release() } }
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
