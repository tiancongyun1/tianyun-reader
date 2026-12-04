package com.tianyun.reader.reader

import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.SystemClock
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.tianyun.reader.R
import com.tianyun.reader.data.ReadSettings
import com.tianyun.reader.tts.TtsController
import com.tianyun.reader.tts.Voice

/**
 * 听书面板。
 *
 * 参考 sakura-read（樱读）的听书面板 + Legado 的朗读设置：
 * - 音色是内置神经语音（不是系统 TTS），男女双音色可切换
 * - 分角色朗读：旁白用主音色，对白自动换另一个
 * - 定时停止
 * - **收起面板不会停止朗读**，播放交给前台服务，通知栏可控制
 */
class ListenSheet(
    context: Context,
    private val bookPath: String,
    private val bookTitle: String,
    private val paragraphs: List<String>,
    private val fromIndex: Int,
    private val settings: ReadSettings
) : BottomSheetDialog(context), TtsController.Listener {

    private var root: View? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val view = LayoutInflater.from(context).inflate(R.layout.sheet_listen, null)
        setContentView(view)
        root = view

        val play = view.findViewById<TextView>(R.id.ttsPlay)
        val speedBar = view.findViewById<SeekBar>(R.id.speedBar)
        val speedValue = view.findViewById<TextView>(R.id.speedValue)

        // 把上次保存的设置灌进控制器
        TtsController.setSpeed(settings.ttsSpeed)
        TtsController.setDialogueMode(settings.ttsDialogue)
        (Voice.BUILT_IN + libraryVoices(context)).firstOrNull { it.key == settings.ttsVoiceKey }
            ?.let { TtsController.setVoice(it) }

        speedBar.progress = ((settings.ttsSpeed - 0.5f) / 0.1f).toInt().coerceIn(0, 15)
        speedValue.text = String.format("%.1fx", settings.ttsSpeed)
        speedBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                val v = 0.5f + progress * 0.1f
                speedValue.text = String.format("%.1fx", v)
                settings.ttsSpeed = v
                TtsController.setSpeed(v)
            }

            override fun onStartTrackingTouch(bar: SeekBar?) {}
            override fun onStopTrackingTouch(bar: SeekBar?) {}
        })

        play.setOnClickListener {
            val s = TtsController.snapshot()
            when {
                s.loading -> Unit
                s.playing -> TtsController.pause()
                s.paused -> TtsController.resume()
                else -> TtsController.play(context, bookPath, bookTitle, paragraphs, fromIndex)
            }
        }

        view.findViewById<View>(R.id.ttsPrev).setOnClickListener { TtsController.prev() }
        view.findViewById<View>(R.id.ttsNext).setOnClickListener { TtsController.next() }

        view.findViewById<View>(R.id.dialogueRow).setOnClickListener {
            val next = !TtsController.snapshot().dialogueMode
            TtsController.setDialogueMode(next)
            settings.ttsDialogue = next
        }

        view.findViewById<View>(R.id.sleep15).setOnClickListener { TtsController.setSleepTimer(15) }
        view.findViewById<View>(R.id.sleep30).setOnClickListener { TtsController.setSleepTimer(30) }
        view.findViewById<View>(R.id.sleep60).setOnClickListener { TtsController.setSleepTimer(60) }
        view.findViewById<View>(R.id.sleepOff).setOnClickListener { TtsController.setSleepTimer(0) }

        // 场景背景音
        val ambienceState = view.findViewById<TextView>(R.id.ambienceState)
        val ambienceBar = view.findViewById<SeekBar>(R.id.ambienceBar)
        com.tianyun.reader.tts.AmbiencePlayer.install(context)
        com.tianyun.reader.tts.AmbiencePlayer.setVolume(settings.ambienceVolume)
        ambienceBar.progress = (settings.ambienceVolume * 100).toInt()
        fun renderAmbience() {
            val on = settings.ambienceEnabled
            com.tianyun.reader.tts.AmbiencePlayer.setEnabled(on)
            ambienceState.text = if (on) "已开启" else "已关闭"
            ambienceState.setTextColor(
                if (on) Color.parseColor("#3E6B5B") else Color.parseColor("#8A7C68")
            )
        }
        renderAmbience()
        view.findViewById<View>(R.id.ambienceRow).setOnClickListener {
            settings.ambienceEnabled = !settings.ambienceEnabled
            renderAmbience()
        }
        ambienceBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val v = progress / 100f
                settings.ambienceVolume = v
                com.tianyun.reader.tts.AmbiencePlayer.setVolume(v)
            }
            override fun onStartTrackingTouch(bar: SeekBar?) {}
            override fun onStopTrackingTouch(bar: SeekBar?) {}
        })

        // 音色库入口：下载 AIShell3 语音包 + 角色映射
        view.findViewById<View>(R.id.voiceLibraryBtn).setOnClickListener {
            val intent = android.content.Intent(context, com.tianyun.reader.tts.VoiceLibraryActivity::class.java)
            context.startActivity(intent)
        }

        TtsController.addListener(this)

        // 注意：这里只注销监听，**不停止播放** —— 收起面板继续读是明确需求
        setOnDismissListener { TtsController.removeListener(this) }
    }

    override fun onTtsChanged(s: TtsController.Snapshot) {
        val view = root ?: return
        val status = view.findViewById<TextView>(R.id.listenStatus) ?: return
        status.post {
            status.text = buildString {
                append(s.message.ifEmpty { "点下面「开始朗读」" })
                if (s.total > 0 && (s.playing || s.paused || s.paragraph > 0)) {
                    val current = (s.paragraph + 1).coerceAtMost(s.total)
                    append("\n第 $current / ${s.total} 段")
                }
                if (s.sleepAtUptime > 0) {
                    val left = ((s.sleepAtUptime - SystemClock.uptimeMillis()) / 60_000L).coerceAtLeast(0)
                    append("\n定时：约 $left 分钟后停止")
                }
            }

            view.findViewById<TextView>(R.id.ttsPlay).text = when {
                s.loading -> "准备中…"
                s.playing -> "暂停"
                s.paused -> "继续"
                else -> "开始朗读"
            }

            val dialogueState = view.findViewById<TextView>(R.id.dialogueState)
            dialogueState.text = if (s.dialogueMode) "已开启" else "已关闭"
            dialogueState.setTextColor(
                if (s.dialogueMode) Color.parseColor("#3E6B5B") else Color.parseColor("#8A7C68")
            )

            renderVoices(view, s.voice)
        }
    }

    /** 音色库里用户已映射的角色（旁白/对白 + 自定义角色卡），映射成可选 Voice */
    private fun libraryVoices(ctx: Context): List<Voice> {
        if (!com.tianyun.reader.tts.NeuralTts.voicePackReady(ctx)) return emptyList()
        val out = mutableListOf<Voice>()
        val store = com.tianyun.reader.tts.VoicePackStore
        val main = store.mainSid(ctx)
        val dialogue = store.dialogueSid(ctx)
        if (main >= 0) store.voiceFor(ctx, main)?.copy(label = "旁白")?.let { out.add(it) }
        if (dialogue >= 0) store.voiceFor(ctx, dialogue)?.copy(label = "对白")?.let { out.add(it) }
        store.roleSids(ctx).forEach { (name, sid) ->
            store.voiceFor(ctx, sid)?.copy(label = name)?.let { out.add(it) }
        }
        return out.distinctBy { it.sid }
    }

    private fun renderVoices(view: View, selected: Voice) {
        val row = view.findViewById<LinearLayout>(R.id.voiceRow)
        val voices = Voice.BUILT_IN + libraryVoices(context)

        if (row.childCount != voices.size) {
            row.removeAllViews()
            voices.forEach { voice ->
                val chip = TextView(context).apply {
                    text = voice.label
                    textSize = 14f
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(14), dp(8), dp(14))
                    layoutParams = LinearLayout.LayoutParams(
                        0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
                    ).apply { setMargins(0, 0, dp(8), 0) }
                }
                chip.setOnClickListener {
                    TtsController.setVoice(voice)
                    settings.ttsVoiceKey = voice.key
                }
                row.addView(chip)
            }
        }

        voices.forEachIndexed { index, voice ->
            val chip = row.getChildAt(index) as? TextView ?: return@forEachIndexed
            val on = voice.key == selected.key
            chip.background = rounded(
                if (on) Color.parseColor("#3E6B5B") else Color.parseColor("#F1EAD9")
            )
            chip.setTextColor(if (on) Color.WHITE else Color.parseColor("#4A3E2C"))
        }
    }

    private fun rounded(color: Int): GradientDrawable = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(10).toFloat()
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()
}
