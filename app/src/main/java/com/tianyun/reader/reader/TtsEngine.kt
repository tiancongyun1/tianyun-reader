package com.tianyun.reader.reader

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import java.util.Locale

/**
 * 阶段 2 听书引擎：用系统 TTS（离线可用，取决于系统已装语音数据）。
 * 支持多音色、语速、上一段/下一段、读完自动续播。
 */
class TtsEngine(
    private val context: Context,
    private var onState: (String) -> Unit
) : TextToSpeech.OnInitListener {

    fun setOnState(listener: (String) -> Unit) { onState = listener }

    private var tts: TextToSpeech? = null
    private var paragraphs: List<String> = emptyList()
    private var current = 0
    private var playing = false
    private val handler = Handler(Looper.getMainLooper())
    var ready = false
        private set

    fun init() {
        try {
            tts = TextToSpeech(context, this)
        } catch (e: Exception) {
            onState("此设备不支持系统听书")
        }
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS && tts != null) {
            val result = tts!!.setLanguage(Locale.CHINESE)
            ready = result != TextToSpeech.LANG_MISSING_DATA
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
                    handler.post { onState("朗读出错，可能缺少中文语音包") }
                }
            })
            onState(if (ready) "听书已就绪" else "设备缺少中文语音数据，请在系统设置里安装")
        } else {
            onState("听书引擎初始化失败")
        }
    }

    /** 可用音色（优先中文，其次所有非联网音色） */
    fun voices(): List<Voice> {
        val all = tts?.voices?.toList() ?: return emptyList()
        val zh = all.filter { it.language.language.lowercase().startsWith("zh") }
        return if (zh.isNotEmpty()) zh else all.filter { !it.isNetworkConnectionRequired }
    }

    fun selectVoice(voice: Voice) {
        try { tts?.voice = voice } catch (e: Exception) { onState("该音色不可用") }
    }

    fun setSpeed(speed: Float) { tts?.setSpeechRate(speed) }

    fun start(texts: List<String>, from: Int) {
        if (texts.isEmpty()) return
        paragraphs = texts
        current = from.coerceIn(0, texts.size - 1)
        playing = true
        speakCurrent()
    }

    private fun speakCurrent() {
        if (!playing || paragraphs.isEmpty()) {
            return
        }
        if (current >= paragraphs.size) {
            playing = false
            onState("本书已读完")
            return
        }
        val text = paragraphs[current]
        val id = "tianyun_$current"
        val params = Bundle().apply { putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, id) }
        val result = tts?.speak(text, TextToSpeech.QUEUE_FLUSH, params, id)
        if (result == TextToSpeech.ERROR) {
            onState("朗读失败，请检查系统语音设置")
        } else {
            onState("朗读中 ${current + 1}/${paragraphs.size} 段")
        }
    }

    fun next() {
        if (current < paragraphs.size - 1) { current++; speakCurrent() }
    }

    fun prev() {
        if (current > 0) { current--; speakCurrent() }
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
        tts?.shutdown()
        tts = null
    }
}
