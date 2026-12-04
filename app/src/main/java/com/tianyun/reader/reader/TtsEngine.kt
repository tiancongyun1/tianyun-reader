package com.tianyun.reader.reader

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale

/**
 * 阶段 2 听书引擎：用系统 TTS（离线与否取决于系统已装语音数据）。
 * 支持多音色、语速、上一段/下一段、读完自动续播，并对"没声音"给出可操作的诊断。
 */
class TtsEngine(
    private val context: Context,
    private var onState: (String) -> Unit
) : TextToSpeech.OnInitListener {

    fun setOnState(listener: (String) -> Unit) {
        onState = listener
    }

    private var tts: TextToSpeech? = null
    private var paragraphs: List<String> = emptyList()
    private var current = 0
    private var playing = false
    private var initStatus: Int? = null
    private var languageResult: Int? = null
    private val handler = Handler(Looper.getMainLooper())
    var ready = false
        private set

    /** 初始化必须显式调用，否则 tts 一直为 null —— 这正是"点了播放没声音"的根因 */
    fun init() {
        if (tts != null) return
        try {
            tts = TextToSpeech(context.applicationContext, this)
        } catch (e: Exception) {
            initStatus = null
            onState("此设备没有可用的系统朗读引擎")
        }
    }

    override fun onInit(status: Int) {
        initStatus = status
        if (status == TextToSpeech.SUCCESS && tts != null) {
            // 用"简体中文"而不是 Locale.CHINESE，兼容更多系统引擎
            languageResult = try {
                tts!!.setLanguage(Locale.SIMPLIFIED_CHINESE)
            } catch (e: Exception) {
                TextToSpeech.LANG_NOT_SUPPORTED
            }
            ready = true // 只要引擎连上，就允许朗读（语言包缺失只是读音可能不准）
            tts!!.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    if (playing) {
                        handler.post {
                            current++
                            speakCurrent()
                        }
                    }
                }
                override fun onError(utteranceId: String?) {
                    handler.post { onState("朗读出错，可试试系统语音设置里更换引擎") }
                }
            })
            onState(diagnose())
        } else {
            ready = false
            onState("朗读引擎连接失败，请到系统设置里检查文字转语音")
        }
    }

    /** 给用户看的状态诊断：明确告诉能不能读、缺什么 */
    fun diagnose(): String {
        if (tts == null) return "朗读引擎未启动"
        if (initStatus != TextToSpeech.SUCCESS) return "朗读引擎连接失败，请检查系统文字转语音设置"
        return when (languageResult) {
            TextToSpeech.LANG_MISSING_DATA -> "已连接朗读引擎，但缺少中文语音数据；可朗读，读音可能不准。建议到系统语音设置下载中文语音包"
            TextToSpeech.LANG_NOT_SUPPORTED -> "当前引擎不支持中文；建议到系统语音设置换一个支持中文的引擎"
            else -> "听书已就绪（系统语音，离线可用）"
        }
    }

    fun isLanguageOk(): Boolean = languageResult == TextToSpeech.SUCCESS

    /** 打开系统 TTS 设置，让用户自己装语音包/换引擎 */
    fun openSystemSettings() {
        val intents = listOf(
            Intent("com.android.settings.TTS_SETTINGS"),
            Intent("android.settings.TTS_SETTINGS")
        )
        for (intent in intents) {
            try {
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
                return
            } catch (e: Exception) {
                // 试下一个
            }
        }
        onState("找不到系统语音设置，请在系统设置中搜索\"文字转语音\"")
    }

    /** 可用音色（优先中文，其次所有非联网音色） */
    fun voices(): List<Voice> {
        val all = try { tts?.voices?.toList() } catch (e: Exception) { null } ?: return emptyList()
        val zh = all.filter { it.locale.language.lowercase(Locale.ROOT).startsWith("zh") }
        return if (zh.isNotEmpty()) zh else all.filter { !it.isNetworkConnectionRequired }
    }

    fun selectVoice(voice: Voice) {
        try { tts?.voice = voice } catch (e: Exception) { onState("该音色不可用") }
    }

    fun setSpeed(speed: Float) { try { tts?.setSpeechRate(speed) } catch (e: Exception) {} }

    fun start(texts: List<String>, from: Int): Boolean {
        if (texts.isEmpty()) return false
        if (tts == null || !ready) {
            onState("朗读引擎还没准备好，请稍候再点播放")
            return false
        }
        paragraphs = texts
        current = from.coerceIn(0, texts.size - 1)
        playing = true
        speakCurrent()
        return true
    }

    private fun speakCurrent() {
        if (!playing || paragraphs.isEmpty()) return
        if (current >= paragraphs.size) {
            playing = false
            onState("本书已读完")
            return
        }
        val text = paragraphs[current]
        val id = "tianyun_$current"
        val params = Bundle().apply { putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, id) }
        val engine = tts
        if (engine == null) {
            playing = false
            onState("朗读引擎未启动")
            return
        }
        val result = try {
            engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, id)
        } catch (e: Exception) {
            TextToSpeech.ERROR
        }
        if (result == TextToSpeech.ERROR) {
            playing = false
            onState("朗读失败，请到系统语音设置更换引擎")
        } else {
            onState("朗读中 ${current + 1}/${paragraphs.size} 段")
        }
    }

    /** 上一段/下一段：暂停状态下点也应该直接读出来，而不是毫无反应 */
    fun next() {
        if (paragraphs.isEmpty()) return
        if (current < paragraphs.size - 1) {
            current++
            playing = true
            speakCurrent()
        } else {
            onState("已经是最后一段了")
        }
    }

    fun prev() {
        if (paragraphs.isEmpty()) return
        if (current > 0) {
            current--
            playing = true
            speakCurrent()
        } else {
            onState("已经是第一段了")
        }
    }

    fun pause() {
        playing = false
        tts?.stop()
        onState("已暂停")
    }

    fun resume() {
        if (paragraphs.isNotEmpty()) { playing = true; speakCurrent() }
    }

    fun isPlaying(): Boolean = playing

    fun stop() {
        playing = false
        tts?.stop()
    }

    fun shutdown() {
        playing = false
        try { tts?.shutdown() } catch (e: Exception) {}
        tts = null
        ready = false
    }
}
