package com.tianyun.reader.data

import android.content.Context
import android.content.SharedPreferences

/** 阅读设置：字号、行距、背景主题、字体、TTS 语速。全部存本地。 */
class ReadSettings(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("read_settings", Context.MODE_PRIVATE)

    var textSize: Int
        get() = prefs.getInt(KEY_TEXT_SIZE, 16)
        set(value) = prefs.edit().putInt(KEY_TEXT_SIZE, value.coerceIn(12, 30)).apply()

    var lineSpacing: Int
        get() = prefs.getInt(KEY_LINE_SPACING, 4)
        set(value) = prefs.edit().putInt(KEY_LINE_SPACING, value.coerceIn(0, 16)).apply()

    /** 0=纸张 1=护眼绿 2=羊皮纸 3=夜间 */
    var themeIndex: Int
        get() = prefs.getInt(KEY_THEME, 0)
        set(value) = prefs.edit().putInt(KEY_THEME, value.coerceIn(0, 3)).apply()

    /** 0=系统默认 1=霞鹜文楷（内置） */
    var fontIndex: Int
        get() = prefs.getInt(KEY_FONT, 0)
        set(value) = prefs.edit().putInt(KEY_FONT, value.coerceIn(0, 1)).apply()

    var ttsSpeed: Float
        get() = prefs.getFloat(KEY_TTS_SPEED, 1.0f)
        set(value) = prefs.edit().putFloat(KEY_TTS_SPEED, value.coerceIn(0.5f, 2.0f)).apply()

    fun saveProgress(bookId: String, paragraph: Int) =
        prefs.edit().putInt("$KEY_PROGRESS$bookId", paragraph).apply()

    fun progress(bookId: String): Int = prefs.getInt("$KEY_PROGRESS$bookId", 0)

    companion object {
        private const val KEY_TEXT_SIZE = "text_size"
        private const val KEY_LINE_SPACING = "line_spacing"
        private const val KEY_THEME = "theme"
        private const val KEY_FONT = "font"
        private const val KEY_TTS_SPEED = "tts_speed"
        private const val KEY_PROGRESS = "progress_"

        val THEME_BG = intArrayOf(0xFFF5EFE0.toInt(), 0xFFE3EDE0.toInt(), 0xFFF0E2C8.toInt(), 0xFF22201E.toInt())
        val THEME_TEXT = intArrayOf(0xFF2B2620.toInt(), 0xFF25301F.toInt(), 0xFF3A2C1A.toInt(), 0xFFD8D0C4.toInt())
        val THEME_NAME = arrayOf("纸张", "护眼", "羊皮", "夜间")
        val FONT_NAME = arrayOf("系统", "霞鹜文楷")
    }
}
