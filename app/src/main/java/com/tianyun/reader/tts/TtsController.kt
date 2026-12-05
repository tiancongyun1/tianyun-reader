package com.tianyun.reader.tts

import android.content.Context
import android.content.Intent
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.tianyun.reader.llm.SceneDirector
import java.util.concurrent.CopyOnWriteArraySet

/**
 * 听书的全局控制器。
 *
 * 设计参考：
 * - sakura-read（樱读）：播放与页面解耦，退出阅读页继续读；后台预合成下一段；旁白/对白分角色
 * - Legado（阅读3）：朗读引擎可替换、语速独立可调、读完自动接下一段
 * - VoxSherpa TTS：按句合成 + AudioTrack 播放，首音快
 *
 * 播放线程 + 状态都放在这个单例里，前台服务只负责保活和通知栏按钮，
 * 所以收起面板、退出阅读页、锁屏都不会中断。
 */
object TtsController {

    data class Snapshot(
        val playing: Boolean = false,
        val paused: Boolean = false,
        val loading: Boolean = false,
        val paragraph: Int = 0,
        val total: Int = 0,
        val message: String = "",
        val voice: Voice = Voice.CHAOWEN,
        val speed: Float = 1.0f,
        val dialogueMode: Boolean = true,
        val sleepAtUptime: Long = 0L
    )

    interface Listener {
        fun onTtsChanged(snapshot: Snapshot)
    }

    private val listeners = CopyOnWriteArraySet<Listener>()

    @Volatile private var snapshot = Snapshot()

    @Volatile private var running = false
    @Volatile private var halted = false

    private var appContext: Context? = null
    private val player = SpeechPlayer()
    private val pipeline = SpeechPipeline()
    private var worker: Thread? = null

    // 音频焦点：来电话/别的 App 出声时暂停，拔耳机也走这条，不抢焦点
    private var audioManager: AudioManager? = null
    private var focusRequest: AudioFocusRequest? = null
    @Volatile private var transientPause = false
    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (transientPause && running) {
                    transientPause = false
                    resume()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS -> {
                transientPause = false
                if (running && !halted) pause()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (running && !halted) {
                    transientPause = true
                    pause()
                }
            }
        }
    }

    private var paragraphs: List<String> = emptyList()
    private var index = 0
    private var voice = Voice.CHAOWEN
    private var speed = 1.0f
    private var dialogueMode = true

    /** AI 场景导演的结论（逐段的场景 + 对白性别）；null = 未分析，走关键词规则 */
    @Volatile
    private var scenePlan: SceneDirector.Plan? = null
    private val genderVoices = HashMap<Char, Voice>()
    /** 角色名 -> 音色：一次分析内同角色始终同声；用户自己命名的角色卡优先 */
    private val roleVoices = HashMap<String, Voice>()
    private val usedVoiceKeys = HashSet<String>()

    var bookPath: String = ""
        private set
    var bookTitle: String = ""
        private set

    fun addListener(listener: Listener) {
        listeners.add(listener)
        listener.onTtsChanged(snapshot)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun snapshot(): Snapshot = snapshot

    fun isReading(path: String): Boolean = running && bookPath == path

    private fun publish(block: (Snapshot) -> Snapshot) {
        snapshot = block(snapshot)
        val s = snapshot
        listeners.forEach { runCatching { it.onTtsChanged(s) } }
    }

    /** 开始朗读；同一本书重复调用只调整位置，不会起两个播放线程 */
    fun play(context: Context, path: String, title: String, texts: List<String>, from: Int) {
        if (texts.isEmpty()) return
        appContext = context.applicationContext
        requestFocus()

        if (running && bookPath == path && paragraphs.size == texts.size) {
            if (halted) {
                resume()
            } else if (from != index) {
                index = from.coerceIn(0, texts.size - 1)
                player.abort()
            }
            return
        }

        shutdownLoop()
        if (bookPath != path) {
            scenePlan = null
            genderVoices.clear()
            roleVoices.clear()
            usedVoiceKeys.clear()
        }
        bookPath = path
        bookTitle = title
        paragraphs = texts
        index = from.coerceIn(0, texts.size - 1)
        running = true
        halted = false
        player.reset()
        publish {
            it.copy(
                playing = true, paused = false, loading = true,
                paragraph = index, total = texts.size,
                message = "正在准备离线语音…", voice = voice, speed = speed,
                dialogueMode = dialogueMode
            )
        }
        startService(context)
        worker = Thread({ loop() }, "tianyun-tts").apply {
            isDaemon = true
            start()
        }
    }

    private fun loop() {
        val ctx = appContext ?: return
        AmbiencePlayer.install(ctx)
        if (!NeuralTts.install(ctx)) {
            fail(NeuralTts.lastError.ifEmpty { "内置语音模型安装失败" })
            return
        }
        publish { it.copy(message = "正在加载语音模型…") }
        if (NeuralTts.engine(ctx, voice) == null) {
            fail(NeuralTts.lastError.ifEmpty { "语音引擎加载失败" })
            return
        }
        publish { it.copy(loading = false, message = "朗读中") }

        while (running) {
            if (halted) {
                Thread.sleep(80)
                continue
            }
            if (index >= paragraphs.size) {
                finish()
                return
            }
            val sleepAt = snapshot.sleepAtUptime
            if (sleepAt > 0 && SystemClock.uptimeMillis() >= sleepAt) {
                shutdownLoop()
                publish { it.copy(playing = false, paused = false, message = "定时时间到，已停止朗读", sleepAtUptime = 0L) }
                stopService()
                return
            }

            val segments = SpeechText.segments(paragraphs[index])
            if (segments.isEmpty()) {
                index++
                continue
            }

            // 场景背景音：有 AI 结论就用结论（逐段精确），否则退回关键词规则
            val plan = scenePlan
            val planned = plan?.scenes?.get(index)
            if (planned != null) {
                AmbiencePlayer.follow(AmbiencePlayer.Scene.fromKey(planned))
            } else {
                AmbiencePlayer.observe(paragraphs[index])
            }

            // 预取下一段开头，避免每段开头都要等合成（樱读的做法）
            prefetchParagraph(index + 1)

            var jumped = false
            var failures = 0
            for (seg in segments) {
                if (!running) return
                while (halted && running) Thread.sleep(80)
                if (!running) return

                val wanted = voiceFor(seg.dialogue, index)
                val audio = pipeline.take(ctx, wanted, seg.text, speed)
                    ?: pipeline.take(ctx, voice, seg.text, speed)
                if (audio == null || audio.samples.isEmpty()) {
                    // 连续几句都合成不出来，基本是模型/配置问题，明确报错而不是静默"读完"
                    failures++
                    if (failures >= 3) {
                        fail(NeuralTts.lastError.ifEmpty { "语音合成失败，请重装应用" })
                        return
                    }
                    continue
                }
                failures = 0

                publish {
                    it.copy(
                        playing = true, paused = false, loading = false,
                        paragraph = index, total = paragraphs.size,
                        message = "朗读中 ${index + 1}/${paragraphs.size}"
                    )
                }

                // ducking：朗读时压低背景音，句子播完恢复
                AmbiencePlayer.duck(true)
                val played = player.play(audio.samples, audio.sampleRate)
                AmbiencePlayer.duck(false)
                if (!played) {
                    player.reset()
                    if (!running) return
                    jumped = true
                    break
                }
            }
            if (!running) return
            if (!jumped) index++
            publish { it.copy(paragraph = index) }
        }
    }

    /**
     * 按段落类型选音色。
     * - 内置音色：对白用超文（区分旁白），保持原有行为
     * - 语音包：对白用「对白」角色卡映射的 sid，旁白用「旁白」映射的 sid；
     *   没映射则退回当前 voice
     */
    private fun voiceFor(isDialogue: Boolean, paragraph: Int): Voice {
        if (!dialogueMode) return voice
        // AI 判出这段对白是男是女：按性别换声音，比"对白统一一个音色"更接近分角色
        if (isDialogue) {
            val plan = scenePlan
            val gender = plan?.genders?.get(paragraph)
            val role = plan?.roles?.get(paragraph).orEmpty()
            // 先查角色：林动第一次出现分配一个音色，之后再开口还是同一个
            if (role.isNotEmpty()) voiceForRole(role, gender ?: 'u')?.let { return it }
            if (gender != null) voiceForGender(gender)?.let { return it }
        }
        if (!voice.builtIn && voice.model == "aishell3") {
            val ctx = appContext ?: return voice
            val sid = VoicePackStore.dialogueSid(ctx).takeIf { it >= 0 }
            if (sid != null) return VoicePackStore.voiceFor(ctx, sid) ?: voice
            return voice
        }
        if (isDialogue) return Voice.CHAOWEN
        return voice
    }

    /**
     * 按性别取一个音色：
     * - 没装语音包：男声用超文、女声用小雅（内置就这么两个，够区分）
     * - 装了语音包：从 174 人里挑"青年 + 对应性别"，拿不到再放宽到任意同性别
     * 结果缓存，避免每句都查一遍属性表。
     */
    private fun voiceForGender(gender: Char): Voice? {
        val ctx = appContext ?: return null
        if (!NeuralTts.voicePackReady(ctx)) {
            return if (gender == 'f') Voice.XIAOYA else Voice.CHAOWEN
        }
        genderVoices[gender]?.let { return it }
        val speakers = VoicePackStore.speakers(ctx)
        if (speakers.isEmpty()) return null
        val want = if (gender == 'f') "female" else "male"
        val candidates = SpeakerLabels.filter(ctx, speakers, gender = want)
        val idx = candidates.firstOrNull { SpeakerLabels.info(ctx, speakers[it])?.age == "B" }
            ?: candidates.firstOrNull()
            ?: return null
        val picked = VoicePackStore.voiceFor(ctx, idx) ?: return null
        genderVoices[gender] = picked
        return picked
    }

    /**
     * 按角色分配音色（滚动机制，不预扫全书）：
     * 1) 用户在音色库里手动命名的角色卡最优先；
     * 2) 自动分配时尽量挑一个"还没被别的角色占用"的同性别音色，避免两个人一个声；
     * 3) 没有语音包时只有内置男女声，只能按性别分，这是硬件上限。
     */
    private fun voiceForRole(role: String, gender: Char): Voice? {
        val ctx = appContext ?: return null
        val own = VoicePackStore.roleSids(ctx)[role]
        if (own != null) VoicePackStore.voiceFor(ctx, own)?.let { return it }
        roleVoices[role]?.let { return it }

        var picked: Voice? = null
        if (NeuralTts.voicePackReady(ctx)) {
            val speakers = VoicePackStore.speakers(ctx)
            val want = if (gender == 'f') "female" else if (gender == 'm') "male" else null
            val idxs = if (want == null) speakers.indices.toList()
                else SpeakerLabels.filter(ctx, speakers, gender = want)
            // 先找没被占用的；被占满了就退回同性别复用（总比不读强）
            val voices = idxs.mapNotNull { VoicePackStore.voiceFor(ctx, it) }
            picked = voices.firstOrNull { it.key !in usedVoiceKeys }
                ?: voices.firstOrNull()
        } else {
            picked = if (gender == 'f') Voice.XIAOYA else Voice.CHAOWEN
        }
        if (picked == null) return null
        roleVoices[role] = picked
        usedVoiceKeys.add(picked.key)
        return picked
    }

    /** 应用 AI 场景分析结果（来自 AiSheet），下一次朗读生效 */
    fun applyScenePlan(plan: SceneDirector.Plan) {
        scenePlan = plan
        genderVoices.clear()
        roleVoices.clear()
        usedVoiceKeys.clear()
        publish {
            it.copy(
                message = "已应用 AI 场景：${plan.sceneCount} 段环境声、${plan.roleCount} 个角色、" +
                    "男声 ${plan.maleCount} 段、女声 ${plan.femaleCount} 段"
            )
        }
    }

    fun clearScenePlan() {
        scenePlan = null
        genderVoices.clear()
        roleVoices.clear()
        usedVoiceKeys.clear()
    }

    fun scenePlan(): SceneDirector.Plan? = scenePlan

    private fun prefetchParagraph(pIndex: Int) {
        val ctx = appContext ?: return
        if (pIndex >= paragraphs.size) return
        val segs = SpeechText.segments(paragraphs[pIndex]).take(5)
        for (seg in segs) {
            pipeline.prefetch(ctx, voiceFor(seg.dialogue, pIndex), seg.text, speed)
        }
    }

    private fun finish() {
        abandonFocus()
        running = false
        halted = false
        AmbiencePlayer.stop()
        publish {
            it.copy(
                playing = false, paused = false, loading = false,
                message = "本书已读完", sleepAtUptime = 0L
            )
        }
        stopService()
    }

    private fun fail(message: String) {
        abandonFocus()
        running = false
        halted = false
        AmbiencePlayer.stop()
        publish { it.copy(playing = false, paused = false, loading = false, message = message) }
        stopService()
    }

    fun pause() {
        if (!running) return
        halted = true
        player.pause()
        AmbiencePlayer.duck(true)
        publish { it.copy(paused = true, playing = false, message = "已暂停（可退出页面，回来继续）") }
    }

    fun resume() {
        if (!running) return
        halted = false
        player.resume()
        AmbiencePlayer.duck(false)
        publish { it.copy(paused = false, playing = true, message = "朗读中") }
    }

    fun toggle() {
        if (!running) return
        if (halted) resume() else pause()
    }

    fun next() {
        if (!running || paragraphs.isEmpty()) return
        index = (index + 1).coerceAtMost(paragraphs.size - 1)
        halted = false
        player.abort()
        publish { it.copy(paragraph = index, paused = false, playing = true, message = "下一段") }
    }

    fun prev() {
        if (!running || paragraphs.isEmpty()) return
        index = (index - 1).coerceAtLeast(0)
        halted = false
        player.abort()
        publish { it.copy(paragraph = index, paused = false, playing = true, message = "上一段") }
    }

    fun jumpTo(paragraph: Int) {
        if (!running || paragraphs.isEmpty()) return
        index = paragraph.coerceIn(0, paragraphs.size - 1)
        halted = false
        player.abort()
        publish { it.copy(paragraph = index, paused = false, playing = true, message = "已跳到第 ${index + 1} 段") }
    }

    fun setVoice(v: Voice) {
        if (voice == v) return
        voice = v
        publish { it.copy(voice = v, message = "音色已切换为 ${v.label}") }
    }

    fun setSpeed(value: Float) {
        val v = value.coerceIn(0.5f, 2.0f)
        if (v == speed) return
        speed = v
        // 语速变了，缓存的音频全部作废
        pipeline.clear()
        publish { it.copy(speed = speed) }
    }

    fun setDialogueMode(enabled: Boolean) {
        if (dialogueMode == enabled) return
        dialogueMode = enabled
        publish { it.copy(dialogueMode = enabled, message = if (enabled) "已开启分角色朗读" else "已关闭分角色朗读") }
    }

    /** 定时停止：minutes 分钟后自动停（0 = 取消） */
    fun setSleepTimer(minutes: Int) {
        val at = if (minutes <= 0) 0L else SystemClock.uptimeMillis() + minutes * 60_000L
        publish { it.copy(sleepAtUptime = at, message = if (minutes <= 0) "已取消定时" else "${minutes} 分钟后停止朗读") }
    }

    fun stop() {
        abandonFocus()
        shutdownLoop()
        AmbiencePlayer.stop()
        publish {
            it.copy(playing = false, paused = false, loading = false, message = "已停止朗读", sleepAtUptime = 0L)
        }
        stopService()
    }

    private fun shutdownLoop() {
        running = false
        halted = false
        player.abort()
        player.reset()
        pipeline.clear()
        val t = worker
        worker = null
        if (t != null && t.isAlive) {
            runCatching { t.join(600) }
        }
    }

    /**
     * 请求音频焦点。申请被拒也照常读（有些定制系统会误拒），但后续系统发来的
     * LOSS 事件仍会让我们暂停；这样既不误伤正常播放，也不跟别的 App 抢。
     */
    private fun requestFocus() {
        val ctx = appContext ?: return
        val am = ctx.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        audioManager = am
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    android.media.AudioAttributes.Builder()
                        .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                        .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener(focusListener)
                .setAcceptsDelayedFocusGain(true)
                .build()
            focusRequest = req
            runCatching { am.requestAudioFocus(req) }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                am.requestAudioFocus(
                    focusListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN
                )
            }
        }
    }

    private fun abandonFocus() {
        val am = audioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.abandonAudioFocus(focusListener) }
        }
        focusRequest = null
        transientPause = false
    }

    private fun startService(context: Context) {
        val intent = Intent(context, TtsService::class.java).setAction(TtsService.ACTION_START)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                ContextCompat.startForegroundService(context, intent)
            } else {
                context.startService(intent)
            }
        }
    }

    private fun stopService() {
        appContext?.let { ctx -> runCatching { ctx.stopService(Intent(ctx, TtsService::class.java)) } }
    }
}
