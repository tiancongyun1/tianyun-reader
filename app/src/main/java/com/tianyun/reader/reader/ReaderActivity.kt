package com.tianyun.reader.reader

import android.graphics.Typeface
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tianyun.reader.R
import com.tianyun.reader.data.BookParser
import com.tianyun.reader.data.CommentStore
import com.tianyun.reader.data.ReadSettings
import java.io.File

/**
 * 阶段 2 阅读页：TXT/EPUB 段落阅读 + 段评 + 阅读设置 + 听书 + 进度记忆。
 * 漫画(CBZ) 由 MainActivity 分流到 ComicActivity。
 */
class ReaderActivity : AppCompatActivity() {

    private lateinit var store: CommentStore
    private lateinit var settings: ReadSettings
    private lateinit var adapter: ParagraphAdapter
    private lateinit var tts: TtsEngine
    private var bookId = ""
    private var paragraphs: List<String> = emptyList()
    private var bookTitle = ""
    /** 进度恢复完成前不允许回写，否则会把上次的位置覆盖成 0 */
    private var progressRestored = false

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

        // EPUB 走 BookParser，TXT 复用（BookParser 内部会分流）
        val result = BookParser.parse(book, cacheDir)
        paragraphs = result.paragraphs
        bookTitle = result.title.ifEmpty { book.nameWithoutExtension }

        findViewById<TextView>(R.id.readerTitle).text = bookTitle
        findViewById<TextView>(R.id.readerBack).setOnClickListener { finish() }

        adapter = ParagraphAdapter(
            paragraphs = paragraphs,
            counts = store.counts(bookId),
            onBubbleClick = { index -> showComments(index) }
        )

        val recyclerView = findViewById<RecyclerView>(R.id.paragraphList).apply {
            layoutManager = LinearLayoutManager(this@ReaderActivity)
            this.adapter = this@ReaderActivity.adapter
        }

        findViewById<View>(R.id.btnSettings).setOnClickListener { showSettings() }
        findViewById<View>(R.id.btnListen).setOnClickListener { showListen() }

        applySettings()

        // 恢复上次阅读进度：必须等布局完成后再定位，否则会跳到错误位置
        val saved = settings.progress(bookId).coerceIn(0, paragraphs.size - 1)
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
        tts.shutdown()
    }

    private fun applySettings() {
        // 主题背景与文字色
        findViewById<LinearLayout>(R.id.readerRoot).setBackgroundColor(ReadSettings.THEME_BG[settings.themeIndex])
        // 字号、行距、字体传给 adapter
        val customTypeface: Typeface? = if (settings.fontIndex == 1) {
            try { Typeface.createFromAsset(assets, "fonts/lxgw.ttf") } catch (e: Exception) { null }
        } else null
        adapter.applyStyle(
            size = settings.textSize.toFloat(),
            spacing = settings.lineSpacing,
            color = ReadSettings.THEME_TEXT[settings.themeIndex],
            bubbleBackground = ReadSettings.THEME_BG[settings.themeIndex],
            tf = customTypeface
        )
    }

    private fun showComments(index: Int) {
        CommentSheet(this, bookId, index, store) {
            adapter.updateCounts(store.counts(bookId))
        }.show()
    }

    private fun showSettings() {
        SettingsSheet(this, settings) { applySettings() }.show()
    }

    private fun showListen() {
        // 从当前可见段落开始朗读
        val lm = findViewById<RecyclerView>(R.id.paragraphList).layoutManager as? LinearLayoutManager
        val from = lm?.findFirstVisibleItemPosition()?.coerceAtLeast(0) ?: 0
        ListenSheet(this, tts, paragraphs, settings, from).show()
    }

    /** 记录阅读进度：只有恢复完成后才回写，避免把旧位置覆盖成 0 */
    override fun onStop() {
        super.onStop()
        if (!progressRestored) return
        val lm = findViewById<RecyclerView>(R.id.paragraphList).layoutManager as? LinearLayoutManager
        lm?.findFirstVisibleItemPosition()?.let { pos ->
            if (pos >= 0 && pos < paragraphs.size) settings.saveProgress(bookId, pos)
        }
    }

    companion object {
        const val EXTRA_PATH = "book_path"
    }
}
