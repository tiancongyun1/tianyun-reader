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

    /** 繁体自动转简体：古登堡的中文书大多是繁体，读起来费劲，默认开 */
    var hanSimplified: Boolean
        get() = prefs.getBoolean(KEY_HAN_SIMPLIFIED, true)
        set(value) = prefs.edit().putBoolean(KEY_HAN_SIMPLIFIED, value).apply()

    var ttsSpeed: Float
        get() = prefs.getFloat(KEY_TTS_SPEED, 1.0f)
        set(value) = prefs.edit().putFloat(KEY_TTS_SPEED, value.coerceIn(0.5f, 2.0f)).apply()

    /** 主音色 key（chaowen 男声 / xiaoya 女声） */
    var ttsVoiceKey: String
        get() = prefs.getString(KEY_TTS_VOICE, "chaowen") ?: "chaowen"
        set(value) = prefs.edit().putString(KEY_TTS_VOICE, value).apply()

    /** 分角色朗读：旁白与对白换不同音色 */
    var ttsDialogue: Boolean
        get() = prefs.getBoolean(KEY_TTS_DIALOGUE, true)
        set(value) = prefs.edit().putBoolean(KEY_TTS_DIALOGUE, value).apply()

    /** 场景背景音：默认关闭，用户主动开 */
    var ambienceEnabled: Boolean
        get() = prefs.getBoolean(KEY_AMBIENCE, false)
        set(value) = prefs.edit().putBoolean(KEY_AMBIENCE, value).apply()

    var ambienceVolume: Float
        get() = prefs.getFloat(KEY_AMBIENCE_VOL, 0.3f)
        set(value) = prefs.edit().putFloat(KEY_AMBIENCE_VOL, value.coerceIn(0f, 1f)).apply()

    /** 书架视图：0=书脊 1=网格 */
    var shelfViewMode: Int
        get() = prefs.getInt(KEY_SHELF_VIEW, 0)
        set(value) = prefs.edit().putInt(KEY_SHELF_VIEW, value.coerceIn(0, 1)).apply()

    /** 书架排序：0=最近阅读 1=书名 2=导入时间 */
    var shelfSort: Int
        get() = prefs.getInt(KEY_SHELF_SORT, 0)
        set(value) = prefs.edit().putInt(KEY_SHELF_SORT, value.coerceIn(0, 2)).apply()

    /** 漫画阅读模式（每本书记忆）：每本书的值优先；没设置过的新书用全局默认，默认再没有才 ltr */
    fun comicMode(bookId: String): String {
        val own = prefs.getString("comic_mode_$bookId", null)
        if (!own.isNullOrEmpty()) return own
        return prefs.getString(KEY_COMIC_DEFAULT_MODE, null) ?: "ltr"
    }

    fun setComicMode(bookId: String, mode: String) =
        prefs.edit().putString("comic_mode_$bookId", mode).apply()

    /** 全局默认阅读模式：设过一次后，以后每本新书都从这里起步（Mihon 的"默认+覆盖"两层结构） */
    fun setComicDefaultMode(mode: String) =
        prefs.edit().putString(KEY_COMIC_DEFAULT_MODE, mode).apply()

    fun comicDefaultMode(): String =
        prefs.getString(KEY_COMIC_DEFAULT_MODE, "") ?: ""

    /** 漫画滤镜（每本书记忆）：0=原图 1=灰度 2=反色；新书用全局默认 */
    fun comicFilter(bookId: String): Int {
        if (prefs.contains("comic_filter_$bookId")) return prefs.getInt("comic_filter_$bookId", 0)
        return prefs.getInt(KEY_COMIC_DEFAULT_FILTER, 0)
    }

    fun setComicFilter(bookId: String, filter: Int) =
        prefs.edit().putInt("comic_filter_$bookId", filter.coerceIn(0, 2)).apply()

    fun setComicDefaultFilter(filter: Int) =
        prefs.edit().putInt(KEY_COMIC_DEFAULT_FILTER, filter.coerceIn(0, 2)).apply()

    /** 总段数/总页数：用于书架显示阅读百分比（老数据没有就显示 0，不猜） */
    fun saveProgressTotal(bookId: String, total: Int) =
        prefs.edit().putInt("$KEY_PROGRESS_TOTAL$bookId", total).apply()

    fun progressTotal(bookId: String): Int = prefs.getInt("$KEY_PROGRESS_TOTAL$bookId", 0)

    fun saveProgress(bookId: String, paragraph: Int) =
        prefs.edit().putInt("$KEY_PROGRESS$bookId", paragraph).apply()

    fun progress(bookId: String): Int = prefs.getInt("$KEY_PROGRESS$bookId", 0)

    /** 删书时一并清掉进度，否则同名新书会"继承"旧进度 */
    fun clearProgress(bookId: String) = prefs.edit()
        .remove("$KEY_PROGRESS$bookId")
        .remove("$KEY_PROGRESS_TOTAL$bookId")
        .remove("comic_mode_$bookId")
        .remove("comic_filter_$bookId")
        .apply()

    companion object {
        private const val KEY_TEXT_SIZE = "text_size"
        private const val KEY_LINE_SPACING = "line_spacing"
        private const val KEY_THEME = "theme"
        private const val KEY_FONT = "font"
        private const val KEY_HAN_SIMPLIFIED = "han_simplified"
        private const val KEY_TTS_SPEED = "tts_speed"
        private const val KEY_TTS_VOICE = "tts_voice"
        private const val KEY_TTS_DIALOGUE = "tts_dialogue"
        private const val KEY_AMBIENCE = "ambience_enabled"
        private const val KEY_AMBIENCE_VOL = "ambience_volume"
        private const val KEY_SHELF_VIEW = "shelf_view"
        private const val KEY_COMIC_DEFAULT_MODE = "comic_default_mode"
        private const val KEY_COMIC_DEFAULT_FILTER = "comic_default_filter"
        private const val KEY_SHELF_SORT = "shelf_sort"
        private const val KEY_PROGRESS = "progress_"
        private const val KEY_PROGRESS_TOTAL = "progress_total_"

        val THEME_BG = intArrayOf(0xFFF5EFE0.toInt(), 0xFFE3EDE0.toInt(), 0xFFF0E2C8.toInt(), 0xFF22201E.toInt())
        val THEME_TEXT = intArrayOf(0xFF2B2620.toInt(), 0xFF25301F.toInt(), 0xFF3A2C1A.toInt(), 0xFFD8D0C4.toInt())
        /** 顶栏背景：和正文同色系但略深，夜间模式必须跟着变暗，否则一片亮条很刺眼 */
        val THEME_HEADER = intArrayOf(0xFFE8DCC4.toInt(), 0xFFD4E3D0.toInt(), 0xFFE4D2AE.toInt(), 0xFF2E2B28.toInt())
        val THEME_HEADER_TEXT = intArrayOf(0xFF6B5334.toInt(), 0xFF3C5138.toInt(), 0xFF6B5334.toInt(), 0xFFB8AFA0.toInt())
        /** 段评气泡配色：夜间模式必须换深色底 + 浅色字，否则白底字看不见 */
        val THEME_BUBBLE_BG = intArrayOf(0xFFEDE2CC.toInt(), 0xFFDCE7D8.toInt(), 0xFFE6D6B6.toInt(), 0xFF39352F.toInt())
        val THEME_BUBBLE_TEXT = intArrayOf(0xFF8C6A3F.toInt(), 0xFF4A6B45.toInt(), 0xFF8C6A3F.toInt(), 0xFFC4B49A.toInt())
        val THEME_NAME = arrayOf("纸张", "护眼", "羊皮", "夜间")
        val FONT_NAME = arrayOf("系统", "霞鹜文楷")
    }
}
