package com.tianyun.reader

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ImageView
import android.widget.ListView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tianyun.reader.data.BookMetaStore
import com.tianyun.reader.data.BookRepository
import com.tianyun.reader.data.BookmarkStore
import com.tianyun.reader.data.CommentStore
import com.tianyun.reader.data.HanziConv
import com.tianyun.reader.data.ReadSettings
import com.tianyun.reader.data.store.BookSource
import com.tianyun.reader.data.store.BookSourceStore
import com.tianyun.reader.data.store.SearchAggregator
import com.tianyun.reader.data.store.StoreBook
import com.tianyun.reader.data.store.StoreCache
import com.tianyun.reader.data.store.StoreDownloader
import com.tianyun.reader.data.store.SearchOutcome
import com.tianyun.reader.data.store.SourceKind
import com.tianyun.reader.reader.ComicActivity
import com.tianyun.reader.reader.ReaderActivity
import org.json.JSONArray
import java.io.File
import java.net.URL
import java.util.concurrent.Executors

/**
 * 主页：底部「书架 / 书城」双 tab，各自带「小说 / 漫画」分类。
 *
 * 设计参考（见 docs/STAGE4-ITER3-DESIGN.md）：
 * - 双 tab 各自保持状态 ← Mihon / 微信读书
 * - 书卡封面/书名/作者/简介 ← 微信读书 / 起点
 * - 多源优先级 + 失败自动切换 ← Legado / 樱读 / Olib
 * - 公版书城开箱即用 ← Thorium / Gutendex / 文渊阁
 */
class MainActivity : AppCompatActivity() {

    private lateinit var repo: BookRepository
    private lateinit var store: CommentStore
    private lateinit var bookmarks: BookmarkStore
    private lateinit var settings: ReadSettings
    private lateinit var meta: BookMetaStore
    private lateinit var sources: BookSourceStore
    private lateinit var aggregator: SearchAggregator
    private lateinit var downloader: StoreDownloader

    // 书架视图
    private lateinit var list: RecyclerView
    private lateinit var hint: TextView
    private lateinit var shelfPage: View
    private lateinit var storePage: View
    private lateinit var subtitle: TextView
    private lateinit var tabNovel: TextView
    private lateinit var tabComic: TextView
    private lateinit var searchRow: View
    private lateinit var searchInput: EditText
    private lateinit var selectionBar: View
    private lateinit var selectionInfo: TextView
    private lateinit var plank: View
    private lateinit var btnView: TextView
    private lateinit var btnSort: View
    private lateinit var importButton: View
    private lateinit var btnStoreSources: View
    private lateinit var mainTabShelf: TextView
    private lateinit var mainTabStore: TextView

    // 书城视图
    private lateinit var storeList: RecyclerView
    private lateinit var storeHint: TextView
    private lateinit var storeLoading: View
    private lateinit var storeStatus: TextView

    private val shelfAdapter = ShelfAdapter()
    private val storeAdapter = StoreAdapter()

    private var shelfComic = false
    private var storeComic = false
    private var query = ""
    private var searchOpen = false
    private var selectionMode = false
    private val selected = mutableSetOf<String>()
    private var visibleBooks: List<File> = emptyList()

    private var inStore = false
    private var storeBooks: List<StoreBook> = emptyList()
    private var storeOutcome: SearchOutcome? = null
    private var storeToken = 0
    private val ui = android.os.Handler(android.os.Looper.getMainLooper())
    private val searchDebounce = Runnable { if (inStore) doStoreSearch() else renderShelf() }

    private lateinit var storeCache: StoreCache
    private val coverPool = Executors.newFixedThreadPool(2) { r ->
        Thread(r, "store-cover").apply { isDaemon = true }
    }
    private val failedCovers = java.util.Collections.synchronizedSet(HashSet<String>())
    private val coverCache = object : LruCache<String, Bitmap>((Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val io = Executors.newFixedThreadPool(3)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        repo = BookRepository(this)
        store = CommentStore(this)
        bookmarks = BookmarkStore(this)
        settings = ReadSettings(this)
        meta = BookMetaStore(this)
        sources = BookSourceStore(this)
        // 书城书目多是繁体（古登堡中文书），统一转简体再展示，搜「西游记」也能命中「西遊記」
        aggregator = SearchAggregator(sources) { book ->
            book.copy(
                title = HanziConv.simple(this, book.title),
                author = HanziConv.simple(this, book.author),
                intro = HanziConv.simple(this, book.intro)
            )
        }
        storeCache = StoreCache(this)
        downloader = StoreDownloader(this)

        list = findViewById(R.id.shelfList)
        hint = findViewById(R.id.shelfHint)
        shelfPage = findViewById(R.id.shelfPage)
        storePage = findViewById(R.id.storePage)
        subtitle = findViewById(R.id.subtitle)
        tabNovel = findViewById(R.id.tabNovel)
        tabComic = findViewById(R.id.tabComic)
        searchRow = findViewById(R.id.searchRow)
        searchInput = findViewById(R.id.searchInput)
        selectionBar = findViewById(R.id.selectionBar)
        selectionInfo = findViewById(R.id.selectionInfo)
        plank = findViewById(R.id.shelfPlank)
        btnView = findViewById(R.id.btnView)
        btnSort = findViewById(R.id.btnSort)
        importButton = findViewById(R.id.importButton)
        btnStoreSources = findViewById(R.id.btnStoreSources)
        mainTabShelf = findViewById(R.id.mainTabShelf)
        mainTabStore = findViewById(R.id.mainTabStore)

        storeList = findViewById(R.id.storeList)
        storeHint = findViewById(R.id.storeHint)
        storeLoading = findViewById(R.id.storeLoading)
        storeStatus = findViewById(R.id.storeStatus)

        list.adapter = shelfAdapter
        applyLayoutManager()
        storeList.layoutManager = LinearLayoutManager(this)
        storeList.adapter = storeAdapter

        importButton.setOnClickListener { pickFile() }
        btnSort.setOnClickListener { showSortDialog() }
        btnView.setOnClickListener { toggleViewMode() }
        btnStoreSources.setOnClickListener { showSourceManager() }
        findViewById<View>(R.id.btnSearch).setOnClickListener { toggleSearch(!searchOpen) }
        findViewById<View>(R.id.searchClose).setOnClickListener { toggleSearch(false) }
        findViewById<View>(R.id.selectionDelete).setOnClickListener { deleteSelected() }
        findViewById<View>(R.id.selectionCancel).setOnClickListener { exitSelection() }
        subtitle.setOnClickListener { showStorageDialog() }
        tabNovel.setOnClickListener { switchCategory(false) }
        tabComic.setOnClickListener { switchCategory(true) }
        mainTabShelf.setOnClickListener { switchPage(false) }
        mainTabStore.setOnClickListener { switchPage(true) }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString()?.trim().orEmpty()
                // 书城搜索要联网，输入框每敲一个字就发一轮请求会把线路打爆，做个 450ms 防抖
                ui.removeCallbacks(searchDebounce)
                ui.postDelayed(searchDebounce, if (inStore) 450 else 0)
            }
        })

        btnView.text = if (settings.shelfViewMode == VIEW_SPINE) "▦" else "☰"
        renderShelf()
        updateMainTabs()
    }

    override fun onResume() {
        super.onResume()
        if (::list.isInitialized) renderShelf()
    }

    @Deprecated("Back 分层处理：多选 → 搜索 → 退出")
    override fun onBackPressed() {
        when {
            selectionMode -> exitSelection()
            searchOpen -> toggleSearch(false)
            else -> super.onBackPressed()
        }
    }

    // ---------- 主页切换 ----------

    private fun switchPage(store: Boolean) {
        if (inStore == store) return
        if (selectionMode) exitSelection()
        inStore = store
        shelfPage.visibility = if (store) View.GONE else View.VISIBLE
        storePage.visibility = if (store) View.VISIBLE else View.GONE
        btnStoreSources.visibility = if (store) View.VISIBLE else View.GONE
        btnSort.visibility = if (store) View.GONE else View.VISIBLE
        btnView.visibility = if (store) View.GONE else View.VISIBLE
        importButton.visibility = if (store) View.GONE else View.VISIBLE
        subtitle.text = if (store) "搜索并下载到书架 · 源由自己管理" else {
            "${repo.listBooks().size} 本 · 已用 ${formatSize(repo.totalBytes())} / 20 GB"
        }
        searchInput.hint = if (store) "搜索书名（从已启用的书源）" else "输入书名搜索"
        updateMainTabs()
        updateCategoryTabs()
        if (store && storeBooks.isEmpty()) {
            storeHint.visibility = View.VISIBLE
            doStoreSearch()
        }
    }

    private fun updateMainTabs() {
        mainTabShelf.setTextColor(if (inStore) TAB_IDLE else Color.WHITE)
        mainTabShelf.typeface = if (inStore) null else android.graphics.Typeface.DEFAULT_BOLD
        mainTabStore.setTextColor(if (inStore) Color.WHITE else TAB_IDLE)
        mainTabStore.typeface = if (inStore) android.graphics.Typeface.DEFAULT_BOLD else null
    }

    private fun updateCategoryTabs() {
        val comic = if (inStore) storeComic else shelfComic
        tabNovel.setTextColor(if (comic) TAB_IDLE else Color.WHITE)
        tabNovel.typeface = if (comic) null else android.graphics.Typeface.DEFAULT_BOLD
        tabComic.setTextColor(if (comic) Color.WHITE else TAB_IDLE)
        tabComic.typeface = if (comic) android.graphics.Typeface.DEFAULT_BOLD else null
    }

    private fun switchCategory(comic: Boolean) {
        if (inStore) {
            if (storeComic == comic) return
            storeComic = comic
            doStoreSearch()
        } else {
            if (shelfComic == comic) return
            shelfComic = comic
            if (selectionMode) exitSelection()
            renderShelf()
        }
        updateCategoryTabs()
    }

    // ---------- 书架渲染 ----------

    private fun applyLayoutManager() {
        if (settings.shelfViewMode == VIEW_SPINE) {
            list.layoutManager = LinearLayoutManager(this, RecyclerView.HORIZONTAL, false)
            list.setPadding(dp(8), dp(4), dp(8), dp(10))
        } else {
            list.layoutManager = GridLayoutManager(this, 3)
            list.setPadding(dp(6), dp(8), dp(6), dp(14))
        }
        plank.visibility = if (settings.shelfViewMode == VIEW_SPINE) View.VISIBLE else View.GONE
    }

    private fun renderShelf() {
        val all = repo.listBooks()
        val books = all
            .filter { if (shelfComic) it.extension.lowercase() in BookRepository.COMIC_EXT else it.extension.lowercase() !in BookRepository.COMIC_EXT }
            .filter { query.isEmpty() || it.nameWithoutExtension.contains(query, ignoreCase = true) }

        visibleBooks = sortBooks(books)
        shelfAdapter.submit(visibleBooks)

        val empty = visibleBooks.isEmpty()
        list.visibility = if (empty) View.GONE else View.VISIBLE
        hint.visibility = if (empty) View.VISIBLE else View.GONE
        hint.text = when {
            query.isNotEmpty() -> "没有找到名字里带「$query」的书"
            shelfComic -> "还没有漫画。\n点右上角「＋ 导入」，选 .cbz / .zip / .pdf，导入后点封面翻看。"
            else -> getString(R.string.hint_stage0)
        }
        updateCategoryTabs()
        if (!inStore) subtitle.text = "${all.size} 本 · 已用 ${formatSize(repo.totalBytes())} / 20 GB"
        updateSelectionInfo()
    }

    private fun sortBooks(books: List<File>): List<File> = when (settings.shelfSort) {
        SORT_NAME -> books.sortedBy { it.nameWithoutExtension.lowercase() }
        SORT_ADDED -> books.sortedByDescending { it.lastModified() }
        else -> books.sortedByDescending {
            meta.lastRead(it.name).takeIf { t -> t > 0 } ?: it.lastModified()
        }
    }

    // ---------- 书城 ----------

    private fun toggleSearch(open: Boolean) {
        if (selectionMode && open) exitSelection()
        searchOpen = open
        searchRow.visibility = if (open) View.VISIBLE else View.GONE
        if (open) {
            searchInput.requestFocus()
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showSoftInput(searchInput, InputMethodManager.SHOW_IMPLICIT)
        } else {
            searchInput.setText("")
            query = ""
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.hideSoftInputFromWindow(searchInput.windowToken, 0)
            if (inStore) doStoreSearch() else renderShelf()
        }
    }

    private fun doStoreSearch() {
        val token = ++storeToken
        val q = query
        val comic = storeComic

        // 先拿本地缓存立刻铺满列表（进书城不再对着转圈等境外接口）
        val cached = storeCache.load(q, comic, 1)
        if (cached != null) {
            showStoreBooks(cached, null)
            storeStatus.visibility = View.VISIBLE
            storeStatus.text = "正在刷新…"
        } else {
            storeLoading.visibility = View.VISIBLE
            storeList.visibility = View.GONE
            storeHint.visibility = View.GONE
            storeStatus.visibility = View.GONE
        }

        io.execute {
            // 第 1 页一到就先铺上去，不能等第 2 页——那样等于把首屏又拖慢一个来回
            var outcome = aggregator.search(q, comic, 1)
            var usedQuery = q
            // 繁体库里搜不到时，把「西游记」换成「西遊記」再搜一次（只在空结果时才多花一次请求）
            if (outcome.books.isEmpty() && q.isNotEmpty()) {
                val traditional = HanziConv.toTraditional(this, q)
                if (traditional != q) {
                    val retry = aggregator.search(traditional, comic, 1)
                    if (retry.books.isNotEmpty()) {
                        outcome = retry
                        usedQuery = traditional
                    }
                }
            }
            runOnUiThread {
                if (token != storeToken || isFinishing || isDestroyed || !inStore) return@runOnUiThread
                storeLoading.visibility = View.GONE
                storeOutcome = outcome
                if (outcome.books.isNotEmpty()) storeCache.save(q, comic, 1, outcome.books)
                showStoreBooks(outcome.books, outcome)
                if (outcome.hasError && outcome.books.isNotEmpty()) {
                    val failed = outcome.results.count { it.error != null }
                    storeStatus.text = "$failed 个书源失败，其余结果已显示（点这里看详情）"
                    storeStatus.visibility = View.VISIBLE
                    storeStatus.setOnClickListener { showOutcomeDialog() }
                } else {
                    storeStatus.visibility = View.GONE
                }
            }

            // 第 1 页满页时，再在后台取第 2 页追加，用户往下滑就有新书
            if (outcome.books.size < 20) return@execute
            val page2 = runCatching { aggregator.search(usedQuery, comic, 2) }.getOrNull() ?: return@execute
            if (page2.books.isEmpty()) return@execute
            storeCache.save(q, comic, 2, page2.books)
            runOnUiThread {
                if (token != storeToken || isFinishing || isDestroyed || !inStore) return@runOnUiThread
                val merged = (storeBooks + page2.books).distinctBy { it.key }
                if (merged.size > storeBooks.size) showStoreBooks(merged, storeOutcome)
            }
        }
    }

    /** 列表渲染 + 空态文案（缓存和网络结果共用同一套逻辑） */
    private fun showStoreBooks(books: List<StoreBook>, outcome: SearchOutcome?) {
        storeBooks = books
        storeAdapter.submit(books)
        val empty = books.isEmpty()
        storeList.visibility = if (empty) View.GONE else View.VISIBLE
        storeHint.visibility = if (empty) View.VISIBLE else View.GONE
        if (!empty) return
        storeHint.text = when {
            outcome == null -> "没有找到「$query」。换个词，或在「源」里添加更多书源。"
            outcome.hasError -> "书源都没返回内容。\n" +
                outcome.results.filter { it.error != null }
                    .joinToString("\n") { "· ${it.source.name}：${it.error}" }
            else -> "没有找到「$query」。换个词，或在「源」里添加更多书源。"
        }
    }

    private fun showOutcomeDialog() {
        val outcome = storeOutcome ?: return
        AlertDialog.Builder(this)
            .setTitle("书源状态")
            .setMessage(outcome.results.joinToString("\n\n") { r ->
                if (r.error != null) "✗ ${r.source.name}：${r.error}"
                else "✓ ${r.source.name}：${r.books.size} 本"
            })
            .setPositiveButton("知道了", null)
            .show()
    }

    private fun showBookDetail(book: StoreBook) {
        val msg = "作者：${book.author}\n来源：${book.sourceName}（${if (book.isComic) "漫画" else "小说"}）\n\n${book.intro.take(300)}"
        AlertDialog.Builder(this)
            .setTitle(book.title)
            .setMessage(msg)
            .setNegativeButton("取消", null)
            .setPositiveButton("下载到书架") { _, _ -> downloadBook(book) }
            .show()
    }

    private fun downloadBook(book: StoreBook) {
        Toast.makeText(this, "正在下载《${book.title}》…", Toast.LENGTH_SHORT).show()
        io.execute {
            val result = downloader.download(book, aggregator)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                when (result) {
                    is StoreDownloader.Result.Ok -> {
                        Toast.makeText(this, "《${book.title}》已放入书架", Toast.LENGTH_SHORT).show()
                        renderShelf()
                    }
                    is StoreDownloader.Result.Fail ->
                        Toast.makeText(this, result.reason, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    // ---------- 书源管理 ----------

    private fun showSourceManager() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_sources, null)
        val lv = view.findViewById<ListView>(R.id.sourceList)
        val adapter = SourceListAdapter()
        lv.adapter = adapter
        fun refresh() { adapter.submit(sources.custom()) }
        refresh()

        lv.onItemClickListener = AdapterView.OnItemClickListener { _, _, pos, _ ->
            val src = adapter.getItem(pos) ?: return@OnItemClickListener
            val actions = arrayOf(
                if (src.enabled) "停用" else "启用",
                "上移优先级", "下移优先级", "删除书源"
            )
            AlertDialog.Builder(this)
                .setTitle(src.name)
                .setItems(actions) { _, which ->
                    when (which) {
                        0 -> sources.setEnabled(src.id, !src.enabled)
                        1 -> sources.moveUp(src.id)
                        2 -> sources.moveDown(src.id)
                        3 -> {
                            sources.remove(src.id)
                            Toast.makeText(this, "已删除 ${src.name}", Toast.LENGTH_SHORT).show()
                            doStoreSearch()
                        }
                    }
                    refresh()
                }.show()
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle("书源管理")
            .setMessage("内置：古登堡 / 文渊阁（公版）。自填源按顺序尝试，失败自动切下一个。")
            .setView(view)
            .setNeutralButton("添加 OPDS 地址", null)
            .setPositiveButton("导入 Legado JSON", null)
            .setNegativeButton("关闭", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                promptAddOpds { refresh(); doStoreSearch() }
            }
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                pickSourceJson()
                refresh()
            }
        }
        dialog.show()
    }

    private fun promptAddOpds(onDone: () -> Unit) {
        val box = LayoutInflater.from(this).inflate(R.layout.dialog_two_fields, null)
        val nameField = box.findViewById<EditText>(R.id.fieldName)
        val urlField = box.findViewById<EditText>(R.id.fieldUrl)
        AlertDialog.Builder(this)
            .setTitle("添加 OPDS 书源")
            .setMessage("填入 OPDS 目录地址（如自建 Calibre / 公版书房）。App 不会主动收录任何站点。")
            .setView(box)
            .setNegativeButton("取消", null)
            .setPositiveButton("添加") { _, _ ->
                val name = nameField.text.toString().trim()
                val url = urlField.text.toString().trim()
                if (name.isBlank() || !url.startsWith("http")) {
                    Toast.makeText(this, "名称不能空，地址要以 http 开头", Toast.LENGTH_SHORT).show()
                } else {
                    sources.add(BookSource(
                        id = "opds_${url.hashCode()}", name = name, kind = SourceKind.OPDS,
                        url = url, priority = sources.custom().size + 10
                    ))
                    Toast.makeText(this, "已添加 $name", Toast.LENGTH_SHORT).show()
                    onDone()
                }
            }.show()
    }

    private fun pickSourceJson() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_SOURCE_JSON)
    }

    private fun importSourceJson(uri: Uri) {
        try {
            val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: throw Exception("读不到文件")
            val arr = JSONArray(text)
            val list = (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val url = o.optString("bookSourceUrl").ifBlank { o.optString("url") }
                val name = o.optString("bookSourceName").ifBlank { o.optString("name") }
                if (url.isBlank() || name.isBlank() || !url.startsWith("http")) return@mapNotNull null
                BookSource(
                    id = "legado_${url.hashCode()}",
                    name = name,
                    kind = SourceKind.LEGADO,
                    url = url,
                    searchUrl = o.optString("searchUrl"),
                    ruleJson = o.toString(),
                    priority = sources.custom().size + 10
                )
            }
            if (list.isEmpty()) {
                Toast.makeText(this, "没有识别到有效的书源（需要 bookSourceUrl / bookSourceName / searchUrl）", Toast.LENGTH_LONG).show()
                return
            }
            sources.addAll(list)
            Toast.makeText(this, "已导入 ${list.size} 个书源", Toast.LENGTH_SHORT).show()
            doStoreSearch()
        } catch (e: Exception) {
            Toast.makeText(this, "书源文件解析失败：${e.message?.take(60)}", Toast.LENGTH_LONG).show()
        }
    }

    // ---------- 排序 / 视图 / 多选 ----------

    private fun showSortDialog() {
        val names = arrayOf("最近阅读", "书名", "导入时间")
        AlertDialog.Builder(this)
            .setTitle("书架排序")
            .setSingleChoiceItems(names, settings.shelfSort) { dialog, which ->
                settings.shelfSort = which
                dialog.dismiss()
                renderShelf()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun toggleViewMode() {
        settings.shelfViewMode = if (settings.shelfViewMode == VIEW_SPINE) VIEW_GRID else VIEW_SPINE
        btnView.text = if (settings.shelfViewMode == VIEW_SPINE) "▦" else "☰"
        applyLayoutManager()
        renderShelf()
    }

    private fun enterSelection(bookId: String) {
        selectionMode = true
        selected.clear()
        selected.add(bookId)
        if (searchOpen) toggleSearch(false)
        selectionBar.visibility = View.VISIBLE
        updateSelectionInfo()
        shelfAdapter.notifyDataSetChanged()
    }

    private fun toggleSelection(bookId: String) {
        if (!selected.remove(bookId)) selected.add(bookId)
        if (selected.isEmpty()) exitSelection() else {
            updateSelectionInfo()
            shelfAdapter.notifyDataSetChanged()
        }
    }

    private fun exitSelection() {
        selectionMode = false
        selected.clear()
        selectionBar.visibility = View.GONE
        shelfAdapter.notifyDataSetChanged()
    }

    private fun updateSelectionInfo() {
        selectionInfo.text = "已选 ${selected.size} 本"
    }

    private fun deleteSelected() {
        val targets = visibleBooks.filter { selected.contains(it.name) }
        if (targets.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("删除选中的 ${targets.size} 本？")
            .setMessage("书会从书架移除，对应的阅读进度、段评、书签和排版记忆也会一起删掉。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                var ok = 0
                targets.forEach { file ->
                    if (repo.delete(file)) {
                        settings.clearProgress(file.name)
                        store.clear(file.name)
                        bookmarks.clear(file.name)
                        meta.forget(file.name)
                        ok++
                    }
                }
                Toast.makeText(this, "已删除 $ok 本", Toast.LENGTH_SHORT).show()
                exitSelection()
                renderShelf()
            }
            .show()
    }

    private fun openBook(file: File) {
        meta.touchRead(file.name)
        val isComic = file.extension.lowercase() in BookRepository.COMIC_EXT
        val target = if (isComic) ComicActivity::class.java else ReaderActivity::class.java
        startActivity(Intent(this, target).apply {
            putExtra(ReaderActivity.EXTRA_PATH, file.absolutePath)
        })
    }

    // ---------- 本地导入 ----------

    private fun pickFile() {
        val intent = Intent(Intent.ACTION_GET_CONTENT).apply {
            type = "*/*"
            addCategory(Intent.CATEGORY_OPENABLE)
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQUEST_IMPORT)
    }

    @Suppress("DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        if (requestCode == REQUEST_SOURCE_JSON) {
            importSourceJson(uri)
            return
        }
        if (requestCode != REQUEST_IMPORT) return
        var name = displayName(uri) ?: "导入的书.txt"
        if (!name.contains('.')) name = "$name.txt"
        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext !in BookRepository.SUPPORTED) {
            Toast.makeText(this, "支持 TXT / EPUB / CBZ / ZIP / PDF，这个文件读不了", Toast.LENGTH_LONG).show()
            return
        }
        val size = displaySize(uri) ?: 0L
        val used = repo.totalBytes()
        if (size > 0 && used + size > BookRepository.MAX_STORAGE) {
            showStorageFullDialog(size, used)
            return
        }
        Toast.makeText(this, "正在导入…", Toast.LENGTH_SHORT).show()
        Thread {
            val saved = try { repo.import(this, uri, name) } catch (e: Exception) { null }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (saved != null) {
                    if (repo.totalBytes() > BookRepository.MAX_STORAGE) {
                        repo.delete(saved)
                        showStorageFullDialog(saved.length(), repo.totalBytes())
                        return@runOnUiThread
                    }
                    Toast.makeText(this, "已导入《${saved.nameWithoutExtension}》", Toast.LENGTH_SHORT).show()
                    renderShelf()
                } else {
                    Toast.makeText(this, "导入失败，请换一本书试试", Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
    }

    private fun showStorageFullDialog(incoming: Long, used: Long) {
        AlertDialog.Builder(this)
            .setTitle("书库空间不够了")
            .setMessage("这本要占 ${formatSize(incoming)}，书库已用 ${formatSize(used)}，上限 20 GB。\n\n可以先删掉不看的书，或清理解压缓存。")
            .setNegativeButton("知道了", null)
            .setPositiveButton("去清理") { _, _ -> showStorageDialog() }
            .show()
    }

    private fun showStorageDialog() {
        val used = repo.totalBytes()
        val cache = comicCacheSize()
        AlertDialog.Builder(this)
            .setTitle("存储空间")
            .setMessage("书库：${formatSize(used)} / 20 GB\n漫画解压缓存：${formatSize(cache)}\n\n清理缓存不会删书。")
            .setNegativeButton("关闭", null)
            .setPositiveButton("清理缓存") { _, _ ->
                Toast.makeText(this, "已清理 ${formatSize(clearComicCache())}", Toast.LENGTH_SHORT).show()
            }.show()
    }

    private fun comicCacheSize(): Long = try {
        (cacheDir.listFiles() ?: emptyArray()).filter { it.name.startsWith("comic_") }.sumOf { dirSize(it) }
    } catch (e: Exception) { 0L }

    private fun clearComicCache(): Long {
        val dirs = (cacheDir.listFiles() ?: emptyArray()).filter { it.name.startsWith("comic_") }
        val freed = dirs.sumOf { dirSize(it) }
        dirs.forEach { it.deleteRecursively() }
        return freed
    }

    private fun dirSize(dir: File): Long = try {
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    } catch (e: Exception) { 0L }

    private fun displayName(uri: Uri): String? {
        val cursor = contentResolver.query(uri, null, null, null, null) ?: return null
        cursor.use {
            val i = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (i >= 0 && it.moveToFirst()) return it.getString(i)
        }
        return null
    }

    private fun displaySize(uri: Uri): Long? {
        val cursor = contentResolver.query(uri, null, null, null, null) ?: return null
        cursor.use {
            val i = it.getColumnIndex(OpenableColumns.SIZE)
            if (i >= 0 && it.moveToFirst() && !it.isNull(i)) return it.getLong(i)
        }
        return null
    }

    private fun formatSize(bytes: Long): String = when {
        bytes >= 1024L * 1024 * 1024 -> "%.1f GB".format(bytes / 1024.0 / 1024 / 1024)
        bytes >= 1024L * 1024 -> "%.0f MB".format(bytes / 1024.0 / 1024)
        bytes >= 1024 -> "%.0f KB".format(bytes / 1024.0)
        else -> "$bytes B"
    }

    private fun colorFor(name: String): Int = COLORS[Math.abs(name.hashCode()) % COLORS.size]
    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun loadCover(url: String, iv: ImageView) {
        if (url.isBlank()) {
            iv.setColorFilter(colorFor(iv.hashCode().toString()))
            iv.setImageBitmap(null)
            return
        }
        val cached = coverCache.get(url)
        if (cached != null) {
            iv.setImageBitmap(cached)
            iv.colorFilter = null
            return
        }
        iv.setImageBitmap(null)
        iv.setColorFilter(colorFor(url))
        if (failedCovers.contains(url)) return

        val disk = coverFile(url)
        coverPool.execute {
            val bmp = if (disk.exists()) {
                BitmapFactory.decodeFile(disk.absolutePath)
            } else {
                try {
                    val conn = URL(url).openConnection() as java.net.HttpURLConnection
                    conn.connectTimeout = 6_000
                    conn.readTimeout = 8_000
                    conn.setRequestProperty("User-Agent", "TianyunReader/0.6")
                    conn.inputStream.use { input ->
                        val bytes = input.readBytes()
                        // 封面存盘，下次进书城不用再向境外服务器要图
                        runCatching {
                            disk.parentFile?.mkdirs()
                            disk.writeBytes(bytes)
                        }
                        BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    }
                } catch (e: Exception) {
                    null
                }
            }
            if (bmp == null) failedCovers.add(url) else coverCache.put(url, bmp)
            runOnUiThread {
                if (iv.getTag(R.id.storeCover) == url && bmp != null) {
                    iv.colorFilter = null
                    iv.setImageBitmap(bmp)
                }
            }
        }
    }

    private fun coverFile(url: String): File =
        File(File(cacheDir, "covers"), "${url.hashCode().toLong().and(0xFFFFFFFFL).toString(16)}.img")

    // ---------- Adapter：书架 ----------

    private abstract class BaseHolder(view: View) : RecyclerView.ViewHolder(view) {
        abstract val cover: ImageView
        abstract val title: TextView
        abstract val check: TextView
    }

    private inner class SpineHolder(view: View) : BaseHolder(view) {
        override val cover: ImageView = view.findViewById(R.id.spineCover)
        override val title: TextView = view.findViewById(R.id.spineTitle)
        override val check: TextView = view.findViewById(R.id.spineCheck)
    }

    private inner class GridHolder(view: View) : BaseHolder(view) {
        override val cover: ImageView = view.findViewById(R.id.gridCover)
        override val title: TextView = view.findViewById(R.id.gridTitle)
        override val check: TextView = view.findViewById(R.id.gridCheck)
        val progress: TextView = view.findViewById(R.id.gridProgress)
    }

    private inner class ShelfAdapter : RecyclerView.Adapter<BaseHolder>() {
        private var items: List<File> = emptyList()
        fun submit(newItems: List<File>) { items = newItems; notifyDataSetChanged() }
        override fun getItemViewType(position: Int): Int = settings.shelfViewMode

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): BaseHolder {
            val inflater = LayoutInflater.from(parent.context)
            return if (viewType == VIEW_SPINE) {
                SpineHolder(inflater.inflate(R.layout.item_shelf_spine, parent, false))
            } else {
                GridHolder(inflater.inflate(R.layout.item_shelf_grid, parent, false))
            }
        }

        override fun onBindViewHolder(holder: BaseHolder, position: Int) {
            val file = items[position]
            val bookId = file.name
            holder.title.text = file.nameWithoutExtension
            holder.cover.setColorFilter(colorFor(file.name))
            holder.check.visibility =
                if (selectionMode && selected.contains(bookId)) View.VISIBLE else View.GONE
            if (holder is GridHolder) {
                val total = settings.progressTotal(bookId)
                val done = settings.progress(bookId)
                if (total > 0) {
                    holder.progress.text = "${((done + 1) * 100 / total).coerceIn(0, 100)}%"
                    holder.progress.visibility = View.VISIBLE
                } else holder.progress.visibility = View.GONE
            }
            holder.itemView.setOnClickListener {
                if (selectionMode) toggleSelection(bookId) else openBook(file)
            }
            holder.itemView.setOnLongClickListener {
                if (selectionMode) toggleSelection(bookId) else enterSelection(bookId)
                true
            }
        }

        override fun getItemCount(): Int = items.size
    }

    // ---------- Adapter：书城 ----------

    private inner class StoreHolder(view: View) : RecyclerView.ViewHolder(view) {
        val cover: ImageView = view.findViewById(R.id.storeCover)
        val title: TextView = view.findViewById(R.id.storeTitle)
        val author: TextView = view.findViewById(R.id.storeAuthor)
        val intro: TextView = view.findViewById(R.id.storeIntro)
        val source: TextView = view.findViewById(R.id.storeSource)
        val get: TextView = view.findViewById(R.id.storeGet)
    }

    private inner class StoreAdapter : RecyclerView.Adapter<StoreHolder>() {
        private var items: List<StoreBook> = emptyList()
        fun submit(newItems: List<StoreBook>) { items = newItems; notifyDataSetChanged() }
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): StoreHolder {
            val v = LayoutInflater.from(parent.context).inflate(R.layout.item_store_book, parent, false)
            return StoreHolder(v)
        }
        override fun onBindViewHolder(holder: StoreHolder, position: Int) {
            val b = items[position]
            holder.title.text = b.title
            holder.author.text = b.author
            holder.intro.text = b.intro
            holder.source.text = "${b.sourceName} · ${b.format.uppercase()}"
            holder.cover.setTag(R.id.storeCover, b.coverUrl)
            loadCover(b.coverUrl, holder.cover)
            holder.itemView.setOnClickListener { showBookDetail(b) }
            holder.get.setOnClickListener { downloadBook(b) }
        }
        override fun getItemCount(): Int = items.size
    }

    // ---------- Adapter：书源列表 ----------

    private inner class SourceListAdapter : ArrayAdapter<BookSource>(this, android.R.layout.simple_list_item_1) {
        fun submit(list: List<BookSource>) { clear(); addAll(list); notifyDataSetChanged() }
        override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
            val v = super.getView(position, convertView, parent) as TextView
            val s = getItem(position) ?: return v
            v.text = "${if (s.enabled) "●" else "○"} ${s.name}  [${s.kind.name}]  P${s.priority}"
            v.setTextColor(if (s.enabled) Color.parseColor("#2B2620") else Color.parseColor("#9A9286"))
            return v
        }
    }

    companion object {
        private const val REQUEST_IMPORT = 1001
        private const val REQUEST_SOURCE_JSON = 1002
        private const val VIEW_SPINE = 0
        private const val VIEW_GRID = 1
        private const val SORT_RECENT = 0
        private const val SORT_NAME = 1
        private const val SORT_ADDED = 2
        private val TAB_IDLE = Color.parseColor("#A8B8AC")
        private val COLORS = listOf("#3E6B5B", "#8C4A3F", "#3E5C8C", "#7A6A3A", "#5A4A6E", "#466B70")
            .map { Color.parseColor(it) }
    }
}
