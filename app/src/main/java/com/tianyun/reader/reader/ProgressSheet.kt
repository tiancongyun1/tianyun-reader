package com.tianyun.reader.reader

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog

/** 进度面板：拖动跳到任意段落（微信读书的"进度"同理） */
class ProgressSheet(
    context: Context,
    private val total: Int,
    private val current: Int,
    private val onSeek: (Int) -> Unit
) : BottomSheetDialog(context) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(18), dp(22), dp(26))
            setBackgroundColor(Color.parseColor("#FBF7EE"))
        }

        val title = TextView(context).apply {
            text = "阅读进度"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#2E4A36"))
        }

        val maxValue = (total - 1).coerceAtLeast(1)
        val safeCurrent = current.coerceIn(0, maxValue)

        val label = TextView(context).apply {
            text = "第 ${safeCurrent + 1} / $total 段 · ${safeCurrent * 100 / maxValue}%"
            textSize = 13f
            setTextColor(Color.parseColor("#6B5334"))
            setPadding(0, dp(10), 0, dp(6))
        }

        val bar = SeekBar(context).apply {
            max = maxValue
            progress = safeCurrent
        }
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                label.text = "第 ${progress + 1} / $total 段 · ${progress * 100 / maxValue}%"
            }

            override fun onStartTrackingTouch(seekBar: SeekBar?) {}

            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                onSeek(seekBar?.progress ?: 0)
                dismiss()
            }
        })

        val ratio = TextView(context).apply {
            text = "① ──────────── ● ──────────── ①"
            textSize = 11f
            setTextColor(Color.parseColor("#B0A38E"))
            setPadding(0, dp(2), 0, 0)
        }

        root.addView(title)
        root.addView(label)
        root.addView(bar)
        root.addView(ratio)
        setContentView(root)
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()
}
