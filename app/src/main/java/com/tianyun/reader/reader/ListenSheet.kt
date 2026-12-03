package com.tianyun.reader.reader

import android.content.Context
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.tianyun.reader.R
import com.tianyun.reader.data.ReadSettings

/** 听书面板：播放控制、语速、音色选择 */
class ListenSheet(
    context: Context,
    private val engine: TtsEngine,
    private val paragraphs: List<String>,
    private val settings: ReadSettings,
    private val fromIndex: Int
) : BottomSheetDialog(context) {

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val view = LayoutInflater.from(context).inflate(R.layout.sheet_listen, null)
        setContentView(view)

        val status = view.findViewById<TextView>(R.id.listenStatus)
        val play = view.findViewById<TextView>(R.id.ttsPlay)
        val speedBar = view.findViewById<SeekBar>(R.id.speedBar)
        val speedValue = view.findViewById<TextView>(R.id.speedValue)
        val voiceRow = view.findViewById<LinearLayout>(R.id.voiceRow)

        engine.setOnState { msg ->
            status.post { status.text = msg }
        }

        // 语速：progress 5 = 1.0x，范围 0.5x ~ 2.0x
        speedBar.progress = ((settings.ttsSpeed - 0.5f) / 0.1f).toInt().coerceIn(0, 15)
        fun updateSpeedLabel() {
            val s = 0.5f + speedBar.progress * 0.1f
            speedValue.text = String.format("%.1fx", s)
            settings.ttsSpeed = s
            engine.setSpeed(s)
        }
        updateSpeedLabel()
        speedBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) = updateSpeedLabel()
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        // 音色列表
        val voices = engine.voices()
        if (voices.isEmpty()) {
            voiceRow.addView(TextView(context).apply {
                text = "未检测到可用音色，使用系统默认"
                textSize = 13f
                setTextColor(Color.parseColor("#8A7C68"))
            })
        } else {
            voices.forEach { voice ->
                voiceRow.addView(TextView(context).apply {
                    text = voice.name
                    textSize = 14f
                    setTextColor(Color.parseColor("#332C22"))
                    setBackgroundResource(R.drawable.bg_input)
                    setPadding(16, 20, 16, 20)
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { setMargins(0, 0, 0, 8) }
                    setOnClickListener {
                        engine.selectVoice(voice)
                        status.text = "已切换音色：${voice.name}"
                    }
                })
            }
        }

        play.setOnClickListener {
            if (engine.isPlaying()) {
                engine.pause()
                play.text = "继续"
            } else {
                engine.start(paragraphs, fromIndex)
                play.text = "暂停"
            }
        }
        view.findViewById<View>(R.id.ttsPrev).setOnClickListener { engine.prev() }
        view.findViewById<View>(R.id.ttsNext).setOnClickListener { engine.next() }

        setOnDismissListener { engine.stop() }
    }
}
