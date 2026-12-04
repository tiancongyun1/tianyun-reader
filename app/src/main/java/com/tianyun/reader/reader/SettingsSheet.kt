package com.tianyun.reader.reader

import android.content.Context
import android.graphics.Color
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.tianyun.reader.R
import com.tianyun.reader.data.ReadSettings

/** 阅读设置面板：字号、行距、主题、字体 */
class SettingsSheet(
    context: Context,
    private val settings: ReadSettings,
    private val onChanged: () -> Unit
) : BottomSheetDialog(context) {

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val view = LayoutInflater.from(context).inflate(R.layout.sheet_settings, null)
        setContentView(view)

        val sizeValue = view.findViewById<TextView>(R.id.sizeValue)
        val spaceValue = view.findViewById<TextView>(R.id.spaceValue)
        val themeRow = view.findViewById<LinearLayout>(R.id.themeRow)
        val fontRow = view.findViewById<LinearLayout>(R.id.fontRow)

        fun refresh() {
            sizeValue.text = settings.textSize.toString()
            spaceValue.text = settings.lineSpacing.toString()
            // 主题按钮
            themeRow.removeAllViews()
            ReadSettings.THEME_NAME.forEachIndexed { index, name ->
                val btn = TextView(context).apply {
                    text = name
                    textSize = 14f
                    gravity = android.view.Gravity.CENTER
                    setBackgroundColor(ReadSettings.THEME_BG[index])
                    setTextColor(ReadSettings.THEME_TEXT[index])
                    setPadding(0, 28, 0, 28)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(4, 0, 4, 0)
                    }
                    if (index == settings.themeIndex) {
                        text = "$name ✓"
                        setTextColor(Color.parseColor("#E88B3A"))
                    }
                    setOnClickListener {
                        settings.themeIndex = index
                        refresh()
                        onChanged()
                    }
                }
                themeRow.addView(btn)
            }
            // 字体按钮
            fontRow.removeAllViews()
            ReadSettings.FONT_NAME.forEachIndexed { index, name ->
                val btn = TextView(context).apply {
                    text = if (index == settings.fontIndex) "$name ✓" else name
                    textSize = 14f
                    gravity = android.view.Gravity.CENTER
                    setTextColor(Color.parseColor(if (index == settings.fontIndex) "#E88B3A" else "#6B5334"))
                    setBackgroundResource(R.drawable.bg_input)
                    setPadding(0, 24, 0, 24)
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                        setMargins(4, 0, 4, 0)
                    }
                    setOnClickListener {
                        settings.fontIndex = index
                        refresh()
                        onChanged()
                    }
                }
                fontRow.addView(btn)
            }
        }

        view.findViewById<View>(R.id.sizeMinus).setOnClickListener {
            settings.textSize -= 1; refresh(); onChanged()
        }
        view.findViewById<View>(R.id.sizePlus).setOnClickListener {
            settings.textSize += 1; refresh(); onChanged()
        }
        view.findViewById<View>(R.id.spaceMinus).setOnClickListener {
            settings.lineSpacing -= 1; refresh(); onChanged()
        }
        view.findViewById<View>(R.id.spacePlus).setOnClickListener {
            settings.lineSpacing += 1; refresh(); onChanged()
        }

        // 繁简开关：改完立刻生效，返回阅读页会按新设置重新排版
        val hanToggle = view.findViewById<TextView>(R.id.hanToggle)
        fun renderHan() {
            val on = settings.hanSimplified
            hanToggle.text = if (on) "已开启" else "已关闭"
            hanToggle.background = android.graphics.drawable.GradientDrawable().apply {
                setColor(Color.parseColor(if (on) "#3E6B5B" else "#B9AE9A"))
                cornerRadius = 8 * context.resources.displayMetrics.density
            }
            hanToggle.setTextColor(Color.WHITE)
        }
        hanToggle.setOnClickListener {
            settings.hanSimplified = !settings.hanSimplified
            renderHan()
            onChanged()
        }
        renderHan()

        refresh()
    }
}
