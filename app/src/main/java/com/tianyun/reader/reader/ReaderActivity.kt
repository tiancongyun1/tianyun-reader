package com.tianyun.reader.reader

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.children
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tianyun.reader.R
import com.tianyun.reader.data.BookParser
import com.tianyun.reader.data.BookMetaStore
import com.tianyun.reader.data.BookmarkStore
import com.tianyun.reader.data.Chapter
import com.tianyun.reader.data.Chapters
import com.tianyun.reader.data.CommentStore
import com.tianyun.reader.data.HanziConv
import com.tianyun.reader.data.ReadSettings
import com.tianyun.reader.tts.TtsController
import java.io.File

/**
 * 阅读页（沉浸式）。
 *
 * 布局参考微信读书 / 番茄小说 / sakura-read：
 * 默认只有正文，单击正文唤出顶栏（返回、书名、章节、百分比）和底部工具栏（目录、进度、听书、设置）。
 *
 * 听书交给 TtsController + 前台服务，所以退出本页也在继续读，回来还能接着听。
 */
class ReaderActivity : AppCompatActivity() {

    private lateinit var store: CommentStore
    private lateinit var bookmarks: BookmarkStore
    private lateinit var settings: ReadSettings
    private lateinit var meta: BookMetaStore
    private var adapter: ParagraphAdapter? = null

    private lateinit var recyclerView: RecyclerView
    private lateinit var loading: TextView
    private lateinit var header: LinearLayout
    private lateinit var bottomBar: LinearLayout
    private lateinit var titleView: TextView
    private lateinit var chapterView: TextView
    private lateinit var percentView: TextView
    private lateinit var bookmarkView: TextView
    private lateinit var backView: TextView

    private var bookId = ""
    private var bookPath = ""
    private var paragraphs: List<String> = emptyList()
    private var chapters: List<Chapter> = emptyList()
    private var bookTitle = ""
    private var chromeVisible = false
    private var progressRestored = false
    private var loadToken = 0
    /** 当前正文是按哪种繁简设置排的；切换后必须重新解析，否则看到的是旧文字 */
    private var hanApplied = true
    /** 已加书签的段落下标（缓存一份：滚动时不能每次都去解析 JSON） */
    private var bookmarkSet: Set<Int> = emptySet()

    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_reader)

        val path = intent.getStringExtra(EXTRA_PATH)
        if (path == null) {
            finish()
            return
        }
        val book = File(path)
        if (!book.exists()) {
            finish()
            return
        }

        bookId = book.name
        bookPath = book.absolutePath
        store = CommentStore(this)
        bookmarks = BookmarkStore(this)
        settings = ReadSettings(this)
        meta = BookMetaStore(this)
        meta.touchRead(bookId)

        recyclerView = findViewById(R.id.paragraphList)
        loading = findViewById(R.id.readingLoading)
        header = findViewById(R.id.readerHeader)
        bottomBar = findViewById(R.id.readerBottom)
        titleView = findViewById(R.id.readerTitle)
        chapterView = findViewById(R.id.readerChapter)
        percentView = findViewById(R.id.readerPercent)
        bookmarkView = findViewById(R.id.readerBookmark)
        backView = findViewById(R.id.readerBack)

        recyclerView.layoutManager = LinearLayoutManager(this)
        recyclerView.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                updateHeaderInfo()
            }
        })

        titleView.text = book.nameWithoutExtension
        backView.setOnClickListener { finish() }
        bookmarkView.setOnClickListener { showBookmarks() }
        findViewById<View>(R.id.navCatalog).setOnClickListener { showCatalog() }
        findViewById<View>(R.id.navProgress).setOnClickListener { showProgress() }
        findViewById<View>(R.id.navListen).setOnClickListener { showListen() }
        findViewById<View>(R.id.navAi).setOnClickListener { showAi() }
        findViewById<View>(R.id.navSettings).setOnClickListener { showSettings() }

        loadBook(book)
    }

    private fun loadBook(book: File) {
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
            // 繁转简在后台线程做：26 万字的书也就百来毫秒，但不能放在主线程
            val items = if (settings.hanSimplified) {
                result.paragraphs.map { HanziConv.toSimplified(this, it) }
            } else result.paragraphs
            main.post {
                if (token != loadToken || isFinishing || isDestroyed) return@post
                bindContent(items, result.title, result.chapters)
            }
        }.start()
    }

    private fun bindContent(items: List<String>, title: String, bookChapters: List<Chapter>) {
        loading.visibility = View.GONE
        hanApplied = settings.hanSimplified
        paragraphs = items
        chapters = bookChapters
        bookmarkSet = bookmarks.marked(bookId)
        bookTitle = title.ifEmpty { bookId.substringBeforeLast('.') }
        titleView.text = bookTitle

        val newAdapter = ParagraphAdapter(
            paragraphs = paragraphs,
            counts = store.counts(bookId),
            onBubbleClick = { index -> showComments(index) },
            onTextClick = { toggleChrome() },
            onExplainClick = { text ->
                val found = com.tianyun.reader.llm.LocalDictionary.findWord(text)
                AiSheet(this, chapterText(), found?.first ?: "", paragraphs, currentPosition()).show()
            },
            onBookmarkClick = { index -> toggleBookmark(index) },
            bookmarks = bookmarkSet
        )
        adapter = newAdapter
        recyclerView.adapter = newAdapter
        applySettings()

        // 正在朗读这本书时，优先跳到朗读位置；否则用上次阅读进度
        val resumedByTts = TtsController.isReading(bookPath)
        val saved = if (resumedByTts) TtsController.snapshot().paragraph else settings.progress(bookId)
        val target = saved.coerceIn(0, (paragraphs.size - 1).coerceAtLeast(0))

        recyclerView.post {
            if (target > 0) {
                (recyclerView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(target, 0)
            }
            progressRestored = true
            updateHeaderInfo()
        }
    }

    // ---------- 沉浸式工具栏 ----------

    private fun toggleChrome() {
        setChrome(!chromeVisible)
    }

    private fun setChrome(visible: Boolean) {
        chromeVisible = visible
        val state = if (visible) View.VISIBLE else View.GONE
        header.visibility = state
        bottomBar.visibility = state
        if (visible) updateHeaderInfo()
    }

    private fun updateHeaderInfo() {
        val pos = currentPosition()
        percentView.text = "${percent()}%"
        // 当前这一段有书签就把图标点亮，扫一眼就知道自己在书签上
        bookmarkView.alpha = if (pos in bookmarkSet) 1f else 0.45f
        if (chapters.isEmpty()) {
            chapterView.text = ""
            return
        }
        val index = Chapters.indexOf(chapters, pos)
        chapterView.text = if (index in chapters.indices) chapters[index].title else ""
    }

    private fun currentPosition(): Int {
        val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return 0
        return lm.findFirstVisibleItemPosition().coerceAtLeast(0)
    }

    private fun percent(): Int {
        if (paragraphs.isEmpty()) return 0
        val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return 0
        val last = lm.findLastVisibleItemPosition().coerceAtLeast(0)
        return ((last + 1) * 100 / paragraphs.size).coerceIn(0, 100)
    }

    /** 当前章节正文（有章节用章节区间，没有就取全文前 2 万字符），供摘要使用 */
    private fun chapterText(): String {
        if (paragraphs.isEmpty()) return ""
        val index = if (chapters.isEmpty()) -1 else Chapters.indexOf(chapters, currentPosition())
        val (start, end) = if (index in chapters.indices) {
            val s = chapters[index].start.coerceIn(0, paragraphs.lastIndex)
            val e = if (index + 1 < chapters.size) chapters[index + 1].start else paragraphs.size
            s to e.coerceIn(s + 1, paragraphs.size)
        } else 0 to paragraphs.size.coerceAtMost(2000)
        return paragraphs.subList(start, end).joinToString("\n")
    }

    // ---------- 底部工具栏五个入口 ----------

    private fun showCatalog() {
        if (chapters.isEmpty()) {
            Toast.makeText(this, "这本书没识别到章节标题，可以用「进度」跳转", Toast.LENGTH_SHORT).show()
            return
        }
        setChrome(false)
        ChapterSheet(this, chapters, currentPosition()) { start -> jumpTo(start) }.show()
    }

    private fun showProgress() {
        setChrome(false)
        ProgressSheet(this, paragraphs.size, currentPosition()) { target -> jumpTo(target) }.show()
    }

    /** 当前段落在哪一章（书签存章节名用；没识别到章节就留空） */
    private fun chapterTitleAt(position: Int): String {
        if (chapters.isEmpty()) return ""
        val index = Chapters.indexOf(chapters, position)
        return if (index in chapters.indices) chapters[index].title else ""
    }

    /** 正文长按「把这段加为书签」：同一段再点一次就取消 */
    private fun toggleBookmark(position: Int) {
        if (paragraphs.isEmpty()) return
        val pos = position.coerceIn(0, paragraphs.size - 1)
        val added = bookmarks.toggle(bookId, pos, chapterTitleAt(pos), paragraphs[pos])
        bookmarkSet = bookmarks.marked(bookId)
        adapter?.updateBookmarks(bookmarkSet)
        updateHeaderInfo()
        Toast.makeText(
            this,
            if (added) "已加书签 · 第 ${pos + 1} 段" else "已取消这个位置的书签",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun showBookmarks() {
        if (paragraphs.isEmpty()) return
        setChrome(false)
        val pos = currentPosition()
        BookmarkSheet(
            context = this,
            bookId = bookId,
            store = bookmarks,
            total = paragraphs.size,
            current = pos,
            chapterTitle = chapterTitleAt(pos),
            currentPreview = paragraphs.getOrElse(pos) { "" },
            onJump = { target -> jumpTo(target) },
            onChanged = {
                bookmarkSet = bookmarks.marked(bookId)
                adapter?.updateBookmarks(bookmarkSet)
                updateHeaderInfo()
            }
        ).show()
    }

    private fun showAi() {
        // 场景分析从"当前位置"开始，所以要把整本书的段落和当前位置一起带过去
        AiSheet(this, chapterText(), "", paragraphs, currentPosition()).show()
    }

    private fun showListen() {
        if (paragraphs.isEmpty()) return
        ensureNotificationPermission()
        setChrome(false)
        ListenSheet(this, bookPath, bookTitle, paragraphs, currentPosition(), settings).show()
    }

    private fun showSettings() {
        SettingsSheet(this, settings) {
            if (settings.hanSimplified != hanApplied) {
                // 繁简换了，正文得重新解析：先记住现在看到第几段，重排后回到同一处
                val keep = currentPosition()
                settings.saveProgress(bookId, keep)
                loadBook(File(bookPath))
            } else {
                applySettings()
            }
        }.show()
    }

    private fun jumpTo(position: Int) {
        if (paragraphs.isEmpty()) return
        val target = position.coerceIn(0, paragraphs.size - 1)
        (recyclerView.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(target, 0)
        // 正在朗读时，跳转也要带着朗读位置一起走，否则读的还是老地方
        if (TtsController.isReading(bookPath)) TtsController.jumpTo(target)
        updateHeaderInfo()
    }

    private fun showComments(index: Int) {
        setChrome(false)
        CommentSheet(this, bookId, index, store) {
            adapter?.updateCounts(store.counts(bookId))
        }.show()
    }

    // ---------- 样式 ----------

    private fun applySettings() {
        val theme = settings.themeIndex.coerceIn(0, ReadSettings.THEME_BG.size - 1)
        findViewById<FrameLayout>(R.id.readerRoot).setBackgroundColor(ReadSettings.THEME_BG[theme])

        // 工具栏半透明浮在正文上，和微信读书一样不过度遮挡
        val barBg = withAlpha(ReadSettings.THEME_HEADER[theme], 0xF2)
        header.setBackgroundColor(barBg)
        bottomBar.setBackgroundColor(barBg)

        val barText = ReadSettings.THEME_HEADER_TEXT[theme]
        titleView.setTextColor(ReadSettings.THEME_TEXT[theme])
        chapterView.setTextColor(barText)
        percentView.setTextColor(barText)
        backView.setTextColor(barText)
        bottomBar.children.forEach { (it as? TextView)?.setTextColor(barText) }
        loading.setTextColor(barText)

        runCatching {
            window.statusBarColor = ReadSettings.THEME_HEADER[theme]
            WindowCompat.getInsetsController(window, window.decorView)
                .isAppearanceLightStatusBars = theme != 3
        }

        val customTypeface: Typeface? = if (settings.fontIndex == 1) {
            try {
                Typeface.createFromAsset(assets, "fonts/lxgw.ttf")
            } catch (e: Exception) {
                null
            }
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

    private fun withAlpha(color: Int, alpha: Int): Int = (color and 0x00FFFFFF) or (alpha shl 24)

    // ---------- 听书跟随 ----------

    private val ttsListener = object : TtsController.Listener {
        override fun onTtsChanged(s: TtsController.Snapshot) {
            if (!TtsController.isReading(bookPath)) return
            if (!s.playing) return
            val position = s.paragraph
            if (position !in paragraphs.indices) return
            recyclerView.post {
                val lm = recyclerView.layoutManager as? LinearLayoutManager ?: return@post
                val first = lm.findFirstVisibleItemPosition()
                val last = lm.findLastVisibleItemPosition()
                // 只在朗读段落跑出屏幕时才滚，避免每句都抖动
                if (position < first || position > last) {
                    lm.scrollToPositionWithOffset(position, 0)
                }
                updateHeaderInfo()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        TtsController.addListener(ttsListener)
    }

    override fun onStop() {
        super.onStop()
        TtsController.removeListener(ttsListener)
        if (!progressRestored || paragraphs.isEmpty()) return
        val position = currentPosition()
        if (position in paragraphs.indices) settings.saveProgress(bookId, position)
        // 总段数一起存：书架网格卡片用它算百分比
        settings.saveProgressTotal(bookId, paragraphs.size)
    }

    override fun onDestroy() {
        super.onDestroy()
        loadToken++
        TtsController.removeListener(ttsListener)
    }

    private fun ensureNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(
            this, Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            ActivityCompat.requestPermissions(
                this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATION
            )
        }
    }

    companion object {
        const val EXTRA_PATH = "book_path"
        private const val REQUEST_NOTIFICATION = 9001
    }
}
