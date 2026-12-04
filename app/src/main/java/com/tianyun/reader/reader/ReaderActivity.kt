package com.tianyun.reader.reader

import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tianyun.reader.R
import com.tianyun.reader.data.BookParser
import com.tianyun.reader.data.CommentStore
import com.tianyun.reader.data.ReadSettings
import java.io.File

/**
 * 阅读页：TXT/EPUB 段落阅读 + 段评 + 阅读设置 + 听书 + 进度记忆。
 * 漫画(CBZ) 由 MainActivity 分流到 ComicActivity。
 */
class ReaderActivity : AppCompatActivity() {

    private lateinit var store: CommentStore
    private lateinit var settings: ReadSettings
    private lateinit var tts: TtsEngine
    private var adapter: ParagraphAdapter? = null
    private lateinit var recyclerView: RecyclerView
    private lateinit var loading: TextView
    private var bookId = ""
    private var paragraphs: List<String> = emptyList()
    private var bookTitle = ""
    private val main = Handler(Looper.getMainLooper())
    /** 进度恢复完成前不允许回写，否则会把上次的位置覆盖成 0 */
    private var progressRestored = false
    private var loadToken = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_reader)

        val path = intent.getStringExtra(EXTRA_PATH)
        if (path == null) { finish(); return }
        val book = File(path)
        if (!book.exists()) { finish(); return }

        bookId = book.name
        store = CommentStore(this)
        settings = ReadSettings(this)
        tts = TtsEngine(this) { }
        tts.init()   // 必须显式初始化，否则引擎实例为 null，点播放没有任何声音

        recyclerView = findViewById(R.id.paragraphList)
        loading = findViewById(R.id.readingLoading)
        recyclerView.layoutManager = LinearLayoutManager(this)

        findViewById<TextView>(R.id.readerTitle).text = book.nameWithoutExtension
        findViewById<TextView>(R.id.readerBack).setOnClickListener { finish() }
        findViewById<View>(R.id.btnSettings).setOnClickListener { showSettings() }
        findViewById<View>(R.id.btnListen).setOnClickListener { showListen() }

        // 解析放到后台线程：大 EPUB / 上千段的 TXT 在主线程解析会卡住甚至 ANR
        val token = ++loadToken
        // 解析很快时不要闪一下"正在打开"；超过 180ms 还没好再显示
        main.postDelayed({
            if (token == loadToken && paragraphs.isEmpty()) loading.visibility = View.VISIBLE
        }, 180)

        Thread {
            val result = try {
                BookParser.parse(book, cacheDir)
            } catch (e: Exception) {
                BookParser.Result(listOf("打开失败：${e.message ?: "未知错误"}"))
            }
            main.post {
                if (token != loadToken || isFinishing || isDestroyed) return@post
                bindContent(result.paragraphs, result.title)
            }
        }.start()
    }

    private fun bindContent(items: List<String>, title: String) {
        loading.visibility = View.GONE
        paragraphs = items
        bookTitle = title.ifEmpty { bookId.substringBeforeLast('.') }
        findViewById<TextView>(R.id.readerTitle).text = bookTitle

        val newAdapter = ParagraphAdapter(
            paragraphs = paragraphs,
            counts = store.counts(bookId),
            onBubbleClick = { index -> showComments(index) }
        )
        adapter = newAdapter
        recyclerView.adapter = newAdapter
        applySettings()

        // 恢复上次阅读进度：必须等布局完成后再定位，否则会跳到错误位置
        val saved = settings.progress(bookId).coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0))
        recyclerView.post {
            if (saved > 0) {
                (recyclerView.layoutManager as? LinearLayoutManager)
                    ?.scrollToPositionWithOffset(saved, 0)
            }
            progressRestored = true
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        loadToken++
        tts.shutdown()
    }

    private fun applySettings() {
        val theme = settings.themeIndex.coerceIn(0, ReadSettings.THEME_BG.size - 1)
        findViewById<LinearLayout>(R.id.readerRoot).setBackgroundColor(ReadSettings.THEME_BG[theme])
        // 顶栏跟着主题走，否则夜间模式下上面挂一条亮色条，比正文还刺眼
        findViewById<LinearLayout>(R.id.readerHeader).setBackgroundColor(ReadSettings.THEME_HEADER[theme])
        findViewById<TextView>(R.id.readerTitle).setTextColor(ReadSettings.THEME_HEADER_TEXT[theme])
        findViewById<TextView>(R.id.readerBack).setTextColor(ReadSettings.THEME_HEADER_TEXT[theme])
        loading.setTextColor(ReadSettings.THEME_HEADER_TEXT[theme])
        // 状态栏也一起配色，浅色主题用深色图标
        runCatching {
            window.statusBarColor = ReadSettings.THEME_HEADER[theme]
            WindowCompat.getInsetsController(window, window.decorView)
                .isAppearanceLightStatusBars = theme != 3
        }

        val customTypeface: Typeface? = if (settings.fontIndex == 1) {
            try { Typeface.createFromAsset(assets, "fonts/lxgw.ttf") } catch (e: Exception) { null }
        } else null
        adapter?.applyStyle(
            size = settings.textSize.toFloat(),
            spacing = settings.lineSpacing,
            color = ReadSettings.THEME_TEXT[theme],
            bubbleBackground = ReadSettings.THEME_BUBBLE_BG[theme],
            bubbleText = ReadSettings.THEME_BUBBLE_TEXT[theme],
            tf = customTypeface
        )
    }

    private fun showComments(index: Int) {
        CommentSheet(this, bookId, index, store) {
            adapter?.updateCounts(store.counts(bookId))
        }.show()
    }

    private fun showSettings() {
        SettingsSheet(this, settings) { applySettings() }.show()
    }

    private fun showListen() {
        if (paragraphs.isEmpty()) return
        // 从当前可见段落开始朗读
        val lm = recyclerView.layoutManager as? LinearLayoutManager
        val from = lm?.findFirstVisibleItemPosition()?.coerceAtLeast(0) ?: 0
        ListenSheet(this, tts, paragraphs, settings, from).show()
    }

    /** 记录阅读进度：只有恢复完成后才回写，避免把旧位置覆盖成 0 */
    override fun onStop() {
        super.onStop()
        if (!progressRestored || paragraphs.isEmpty()) return
        val lm = recyclerView.layoutManager as? LinearLayoutManager
        lm?.findFirstVisibleItemPosition()?.let { pos ->
            if (pos >= 0 && pos < paragraphs.size) settings.saveProgress(bookId, pos)
        }
    }

    companion object {
        const val EXTRA_PATH = "book_path"
    }
}
