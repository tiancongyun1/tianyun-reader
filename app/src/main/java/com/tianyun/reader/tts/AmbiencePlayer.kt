package com.tianyun.reader.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import java.io.File
import kotlin.math.PI
import kotlin.math.sin

/**
 * 场景背景音。
 *
 * 两条路线，按场景选择（不做假音效）：
 * - 雨声 / 风声：**程序化合成**，白噪声低通 / 粉噪声+LFO，零素材零下载；
 * - 枪战：真实 CC0 音效（CI 下载到 assets/ambience），文件存在才响；
 * - 集市：**静音**。合成不出可信的人声嘈杂，不拿噪声冒充菜市场。
 *
 * ducking：朗读时压到 20%，停顿超过 500ms 再用 500ms 平滑恢复（不是硬切）。
 * 参考 Audacity Generate Noise / noice / Paul Kellett 粉噪声滤波器 / 喜马拉雅进出场渐变。
 */
object AmbiencePlayer {

    enum class Scene(val key: String, val label: String) {
        NONE("none", "无"),
        BATTLE("battle", "枪战/战场"),
        MARKET("market", "集市/街市"),
        RAIN("rain", "雨声"),
        WIND("wind", "风声");

        companion object {
            fun fromKey(key: String): Scene = values().firstOrNull { it.key == key } ?: NONE
        }
    }

    private const val STAMP = "ambience_v2"
    private const val SAMPLE_RATE = 22050
    private const val RAMP_MS = 500
    private const val DUCK_FACTOR = 0.20f

    private val handler = Handler(Looper.getMainLooper())
    private var appContext: Context? = null

    @Volatile private var enabled = false
    @Volatile private var volume = 0.3f
    @Volatile private var current = Scene.NONE
    @Volatile private var ducked = false
    @Volatile private var gain = 0f

    private var filePlayer: MediaPlayer? = null
    private var noiseTrack: AudioTrack? = null
    private var ramp: Runnable? = null
    private var restore: Runnable? = null

    // 关键词规则：连续 3 次命中才切，避免比喻句（"枪打出头鸟"）误触发
    private val keywords = mapOf(
        Scene.BATTLE to listOf("枪", "子弹", "射击", "战场", "爆炸", "炮火", "突击", "瞄准"),
        Scene.WIND to listOf("北风", "狂风", "刮风", "风声", "寒风", "大风"),
        Scene.RAIN to listOf("下雨", "雨声", "雨水", "暴雨", "雨点", "淋雨")
    )
    private val hitCount = mutableMapOf<Scene, Int>()

    fun dir(context: Context): File = File(context.filesDir, "ambience")

    /** 枪战音效随包释放；雨/风是合成声，不需要文件。缺素材只影响枪战，其他照常。 */
    fun install(context: Context) {
        appContext = context.applicationContext
        val root = dir(context)
        val stamp = File(root, STAMP)
        if (stamp.exists()) return
        root.mkdirs()
        runCatching {
            context.assets.open("ambience/battle.ogg").use { input ->
                File(root, "battle.ogg").outputStream().use { out -> input.copyTo(out) }
            }
        }
        stamp.writeText("ok")
    }

    fun setEnabled(on: Boolean) {
        enabled = on
        if (!on) stop()
    }

    fun isEnabled(): Boolean = enabled

    fun setVolume(v: Float) {
        volume = v.coerceIn(0f, 1f)
        rampTo(target(), immediate = true)
    }

    fun volume(): Float = volume

    /** 朗读开始/结束：压低 20%，停顿 500ms 后才平滑恢复（短暂停顿不来回拉风箱） */
    fun duck(on: Boolean) {
        if (ducked == on) return
        ducked = on
        restore?.let { handler.removeCallbacks(it) }
        restore = null
        if (on) {
            rampTo(target())
        } else {
            restore = Runnable {
                restore = null
                if (!ducked) rampTo(target())
            }.also { handler.postDelayed(it, 500L) }
        }
    }

    private fun target(): Float = volume * if (ducked) DUCK_FACTOR else 1f

    /** 500ms / 30ms 步进的线性增益渐变，避免人声被"咔"地一下盖住或放开 */
    private fun rampTo(to: Float, immediate: Boolean = false) {
        ramp?.let { handler.removeCallbacks(it) }
        if (immediate) {
            gain = to
            applyGain()
            return
        }
        val from = gain
        val steps = (RAMP_MS / 30).coerceAtLeast(1)
        var step = 0
        val task = object : Runnable {
            override fun run() {
                step++
                gain = from + (to - from) * (step.toFloat() / steps)
                applyGain()
                if (step < steps) handler.postDelayed(this, 30L) else { gain = to; ramp = null }
            }
        }
        ramp = task
        handler.post(task)
    }

    private fun applyGain() {
        filePlayer?.let { runCatching { it.setVolume(gain, gain) } }
        noiseTrack?.let { runCatching { it.setVolume(gain) } }
    }

    /** 从一段文本推断场景，连续 3 次命中同场景才切换 */
    fun observe(text: String): Scene {
        if (!enabled) return Scene.NONE
        val found = keywords.entries.firstOrNull { (_, words) -> words.any { text.contains(it) } }?.key
            ?: return current
        val n = (hitCount[found] ?: 0) + 1
        hitCount[found] = n
        if (n >= 3 && found != current) play(found)
        return current
    }

    /** AI 判定：直接切，不再要求连续命中；none = 停掉，避免上一段的雨声拖着 */
    fun follow(scene: Scene) {
        if (!enabled) return
        if (scene == Scene.NONE) {
            if (current != Scene.NONE) stop()
            return
        }
        if (scene == current) return
        play(scene)
    }

    fun play(scene: Scene) {
        if (!enabled || scene == Scene.NONE) {
            stop()
            return
        }
        // 集市没有可信素材也没有可信合成：明确静音，不造假
        if (scene == Scene.MARKET) {
            stop()
            return
        }
        stopSoundOnly()
        current = scene
        if (scene == Scene.BATTLE) {
            val ctx = appContext ?: return
            val file = File(dir(ctx), "battle.ogg")
            if (!file.exists()) return
            runCatching {
                MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    isLooping = true
                    setDataSource(file.absolutePath)
                    prepare()
                    setVolume(gain, gain)
                    start()
                    filePlayer = this
                }
            }
            return
        }
        // 雨/风：8 秒静态缓冲循环，听不出周期，常驻内存约 350KB
        runCatching {
            val samples = if (scene == Scene.RAIN) rainBuffer() else windBuffer()
            // Builder 没有 setMode：静态缓冲必须用构造函数创建，才能设 MODE_STATIC + 循环点
            val track = AudioTrack(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
                samples.size * 2,
                AudioTrack.MODE_STATIC,
                AudioManager.AUDIO_SESSION_ID_GENERATE
            )
            track.write(samples, 0, samples.size)
            // loopCount = -1 表示无限循环（AudioTrack 没有 setLooping）
            track.setLoopPoints(0, samples.size, -1)
            track.setVolume(gain)
            track.play()
            noiseTrack = track
        }
    }

    /** 雨声：白噪声过一阶低通（雨滴落地的沙沙声），加缓慢幅度起伏 */
    private fun rainBuffer(): ShortArray {
        val n = SAMPLE_RATE * 8
        val out = ShortArray(n)
        var prev = 0f
        var seed = 1234567L
        for (i in 0 until n) {
            // xorshift 伪随机：每次启动同一段声音，行为确定
            seed = seed xor (seed shl 13); seed = seed xor (seed shr 7); seed = seed xor (seed shl 17)
            val white = ((seed and 0xFFFFFF).toFloat() / 0x800000f - 1f)
            prev += 0.18f * (white - prev)
            val envelope = 0.85f + 0.15f * sin(2.0 * PI * i / (SAMPLE_RATE * 3.1))
            out[i] = (prev * envelope * 2.2f * 32767).toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    /** 风声：Paul Kellett 粉噪声（1/f）+ 低频 LFO 起伏，像呼啸而非白噪声嘶嘶 */
    private fun windBuffer(): ShortArray {
        val n = SAMPLE_RATE * 8
        val out = ShortArray(n)
        var b0 = 0f; var b1 = 0f; var b2 = 0f; var b3 = 0f; var b4 = 0f; var b5 = 0f; var b6 = 0f
        var seed = 7654321L
        for (i in 0 until n) {
            seed = seed xor (seed shl 13); seed = seed xor (seed shr 7); seed = seed xor (seed shl 17)
            val white = ((seed and 0xFFFFFF).toFloat() / 0x800000f - 1f)
            b0 = 0.99886f * b0 + white * 0.0555179f
            b1 = 0.99332f * b1 + white * 0.0750759f
            b2 = 0.96900f * b2 + white * 0.1538520f
            b3 = 0.86650f * b3 + white * 0.3104856f
            b4 = 0.55000f * b4 + white * 0.5329522f
            b5 = -0.7616f * b5 - white * 0.0168980f
            val pink = b0 + b1 + b2 + b3 + b4 + b5 + b6 + white * 0.5362f
            b6 = white * 0.115926f
            val lfo = 0.45f + 0.55f * sin(2.0 * PI * i / (SAMPLE_RATE * 2.7)).toFloat()
            out[i] = (pink * 0.11f * lfo * 32767).toInt().coerceIn(-32768, 32767).toShort()
        }
        return out
    }

    private fun stopSoundOnly() {
        filePlayer?.let { runCatching { it.stop(); it.release() } }
        filePlayer = null
        noiseTrack?.let { runCatching { it.stop(); it.release() } }
        noiseTrack = null
    }

    fun stop() {
        stopSoundOnly()
        current = Scene.NONE
        hitCount.clear()
        gain = 0f
    }

    fun release() {
        stop()
        ramp?.let { handler.removeCallbacks(it) }
        restore?.let { handler.removeCallbacks(it) }
        ramp = null
        restore = null
        appContext = null
    }
}
