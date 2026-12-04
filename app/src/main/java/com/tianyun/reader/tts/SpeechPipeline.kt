package com.tianyun.reader.tts

import android.content.Context
import com.k2fsa.sherpa.onnx.GeneratedAudio
import java.util.concurrent.Executors

/**
 * 语音合成流水线：单线程串行合成 + LRU 缓存 + 预取。
 *
 * 参考 sakura-read（樱读）的做法——它靠"后台预合成下一段音频"把段间卡顿消掉。
 * 神经网络 TTS 合成一句话要几百毫秒，如果读一句合成一句，每段开头都会顿一下。
 *
 * 这里用单线程串行（sherpa-onnx 的 OfflineTts 不是线程安全的，不能并发调），
 * 播放线程要句子时优先命中缓存，合成线程提前把后面的句子做好。
 */
class SpeechPipeline {

    private val executor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "tianyun-synth").apply { isDaemon = true }
    }

    private val cache = LinkedHashMap<String, GeneratedAudio>()
    private val lock = Any()

    // 缓存键必须带 model + sid：AIShell3 一个模型有 174 个说话人，
    // 同一个 sid 才是同一个声音，不同 sid 合成结果不同，不能共用缓存
    private fun key(voice: Voice, text: String, speed: Float) =
        "${voice.model}|${voice.sid}|${"%.2f".format(speed)}|$text"

    fun cached(voice: Voice, text: String, speed: Float): GeneratedAudio? =
        synchronized(lock) { cache[key(voice, text, speed)] }

    /** 同步取（缓存命中立即返回；未命中当场合成） */
    fun take(context: Context, voice: Voice, text: String, speed: Float): GeneratedAudio? {
        cached(voice, text, speed)?.let { return it }
        val audio = synth(context, voice, text, speed) ?: return null
        return audio
    }

    /** 异步预合成，不关心结果（结果进缓存） */
    fun prefetch(context: Context, voice: Voice, text: String, speed: Float) {
        if (cached(voice, text, speed) != null) return
        executor.execute {
            runCatching { synth(context, voice, text, speed) }
        }
    }

    private fun synth(context: Context, voice: Voice, text: String, speed: Float): GeneratedAudio? {
        cached(voice, text, speed)?.let { return it }
        val engine = NeuralTts.engine(context, voice) ?: return null
        val audio = try {
            engine.generate(text, voice.sid, speed)
        } catch (e: Throwable) {
            null
        } ?: return null
        synchronized(lock) {
            cache[key(voice, text, speed)] = audio
            if (cache.size > 40) {
                val it = cache.keys.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
        }
        return audio
    }

    fun clear() {
        synchronized(lock) { cache.clear() }
    }

    fun shutdown() {
        clear()
        executor.shutdownNow()
    }
}
