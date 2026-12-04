package com.tianyun.reader.tts

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import java.io.File

/**
 * 场景背景音。
 *
 * 参考：Audible/喜马拉雅的环境音叠加（朗读时自动压低 ducking）、
 * Legado 背景音乐独立音量、KOReader 淡入淡出。
 *
 * 场景识别用关键词规则（不用 LLM——为判断"枪战/菜市场"常驻 1.63GB 模型太浪费），
 * 连续命中才切换，避免比喻句（"枪打出头鸟"）误触发。
 *
 * 音效全部 CC0（sparklinlabs/superpowers-asset-packs），CI 下载到 assets/ambience，
 * 首次启动释放到 filesDir，不进仓库。
 */
object AmbiencePlayer {

    enum class Scene(val key: String, val label: String, val file: String) {
        NONE("none", "无", ""),
        BATTLE("battle", "枪战/战场", "battle.ogg"),
        MARKET("market", "菜市场/街市", "market.ogg"),
        RAIN("rain", "雨声", "rain.ogg");

        companion object {
            fun fromKey(key: String): Scene = values().firstOrNull { it.key == key } ?: NONE
        }
    }

    private const val STAMP = "ambience_v1"

    @Volatile private var enabled = false
    @Volatile private var volume = 0.3f
    @Volatile private var current = Scene.NONE
    @Volatile private var player: MediaPlayer? = null
    private var appContext: Context? = null

    // 场景关键词：连续命中阈值才切换，降低误判
    private val keywords = mapOf(
        Scene.BATTLE to listOf("枪", "子弹", "射击", "战场", "爆炸", "炮火", "突击", "瞄准"),
        Scene.MARKET to listOf("菜市场", "摊位", "吆喝", "集市", "街市", "讨价还价", "小贩"),
        Scene.RAIN to listOf("下雨", "雨声", "雨水", "暴雨", "雨点", "淋雨")
    )
    private var hitCount = mutableMapOf<Scene, Int>()

    fun dir(context: Context): File = File(context.filesDir, "ambience")

    /** 释放 assets 里的精简音效包到私有目录（缺失不报错，背景音功能降级为不可用） */
    fun install(context: Context) {
        appContext = context.applicationContext
        val root = dir(context)
        val stamp = File(root, STAMP)
        if (stamp.exists()) return
        root.mkdirs()
        val names = context.assets.list("ambience") ?: return
        for (n in names) {
            try {
                context.assets.open("ambience/$n").use { input ->
                    File(root, n).outputStream().use { out -> input.copyTo(out) }
                }
            } catch (_: Throwable) {
            }
        }
        if (names.isNotEmpty()) stamp.writeText("ok")
    }

    fun setEnabled(on: Boolean) {
        enabled = on
        if (!on) stop()
    }

    fun isEnabled(): Boolean = enabled

    fun setVolume(v: Float) {
        volume = v.coerceIn(0f, 1f)
        player?.setVolume(effectiveVolume(), effectiveVolume())
    }

    fun volume(): Float = volume

    /** 朗读时压到 25%，句间恢复——ducking，避免盖住人声 */
    private var ducking = false
    fun duck(on: Boolean) {
        if (ducking == on) return
        ducking = on
        player?.setVolume(effectiveVolume(), effectiveVolume())
    }

    private fun effectiveVolume(): Float = volume * if (ducking) 0.25f else 1f

    /** 从一段文本推断场景，连续 3 次命中同场景才切换 */
    fun observe(text: String): Scene {
        if (!enabled) return Scene.NONE
        val found = keywords.entries.firstOrNull { (_, words) -> words.any { text.contains(it) } }?.key
            ?: return current
        val n = (hitCount[found] ?: 0) + 1
        hitCount[found] = n
        if (n >= 3 && found != current) {
            current = found
            play(found)
        }
        return current
    }

    /**
     * AI 判定的场景：直接切，不再要求连续命中（模型看过整段上下文，比关键词可信）。
     * none = 这一段不该有环境音，直接停掉，避免上一段的雨声一直拖着。
     */
    fun follow(scene: Scene) {
        if (!enabled) return
        if (scene == Scene.NONE) {
            if (current != Scene.NONE) stop()
            return
        }
        if (scene == current) return
        play(scene)
    }

    /** 手动指定场景（设置页/调试用） */
    fun play(scene: Scene) {
        val ctx = appContext ?: return
        if (!enabled || scene == Scene.NONE) {
            stop()
            return
        }
        val file = File(dir(ctx), scene.file)
        if (!file.exists()) return
        try {
            player?.let { old ->
                old.setVolume(0f, 0f)
                old.stop()
                old.release()
            }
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
                setVolume(effectiveVolume(), effectiveVolume())
                start()
                player = this
            }
            current = scene
        } catch (_: Throwable) {
            player = null
        }
    }

    fun stop() {
        player?.let { runCatching { it.stop(); it.release() } }
        player = null
        current = Scene.NONE
        hitCount.clear()
    }

    fun release() {
        stop()
        appContext = null
    }
}
