package com.tianyun.reader

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tianyun.reader.data.BookMetaStore
import com.tianyun.reader.data.BookRepository
import com.tianyun.reader.data.CommentStore
import com.tianyun.reader.data.ReadSettings
import com.tianyun.reader.reader.ComicActivity
import com.tianyun.reader.reader.ReaderActivity
import java.io.File

/**
 * 书架：书脊 / 网格双视图，搜索、排序、长按多选批量删除。
 *
 * 设计参考（见 docs/STAGE4-DESIGN.md §1）：
 * - 双视图 + 记忆选择 ← Legado / 樱读
 * - 排序（最近阅读/书名/导入时间） ← Legado / Mihon
 * - 长按多选批量删除 ← Mihon / 樱读
 * - 网格卡片进度角标 ← 樱读
 */
class MainActivity : AppCompatActivity() {

    private lateinit var repo: BookRepository
    private lateinit var store: CommentStore
    private lateinit var settings: ReadSettings
    private lateinit var meta: BookMetaStore

    private lateinit var list: RecyclerView
    private lateinit var hint: TextView
    private lateinit var subtitle: TextView
    private lateinit var tabNovel: TextView
    private lateinit var tabComic: TextView
    private lateinit var searchRow: View
    private lateinit var searchInput: EditText
    private lateinit var selectionBar: View
    private lateinit var selectionInfo: TextView
    private lateinit var plank: View
    private lateinit var btnView: TextView

    private val adapter = ShelfAdapter()
    private var comicTab = false
    private var query = ""
    private var searchOpen = false
    private var selectionMode = false
    private val selected = mutableSetOf<String>()
    private var visibleBooks: List<File> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        repo = BookRepository(this)
        store = CommentStore(this)
        settings = ReadSettings(this)
        meta = BookMetaStore(this)

        list = findViewById(R.id.shelfList)
        hint = findViewById(R.id.shelfHint)
        subtitle = findViewById(R.id.subtitle)
        tabNovel = findViewById(R.id.tabNovel)
        tabComic = findViewById(R.id.tabComic)
        searchRow = findViewById(R.id.searchRow)
        searchInput = findViewById(R.id.searchInput)
        selectionBar = findViewById(R.id.selectionBar)
        selectionInfo = findViewById(R.id.selectionInfo)
        plank = findViewById(R.id.shelfPlank)
        btnView = findViewById(R.id.btnView)

        list.adapter = adapter
        applyLayoutManager()

        findViewById<View>(R.id.importButton).setOnClickListener { pickFile() }
        findViewById<View>(R.id.btnSearch).setOnClickListener { toggleSearch(!searchOpen) }
        findViewById<View>(R.id.btnSort).setOnClickListener { showSortDialog() }
        btnView.setOnClickListener { toggleViewMode() }
        findViewById<View>(R.id.searchClose).setOnClickListener { toggleSearch(false) }
        findViewById<View>(R.id.selectionDelete).setOnClickListener { deleteSelected() }
        findViewById<View>(R.id.selectionCancel).setOnClickListener { exitSelection() }
        subtitle.setOnClickListener { showStorageDialog() }
        tabNovel.setOnClickListener { switchTab(false) }
        tabComic.setOnClickListener { switchTab(true) }

        searchInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                query = s?.toString()?.trim().orEmpty()
                renderShelf()
            }
        })

        btnView.text = if (settings.shelfViewMode == VIEW_SPINE) "▦" else "☰"
        renderShelf()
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
            .filter { if (comicTab) it.extension.lowercase() in BookRepository.COMIC_EXT else it.extension.lowercase() !in BookRepository.COMIC_EXT }
            .filter { query.isEmpty() || it.nameWithoutExtension.contains(query, ignoreCase = true) }

        visibleBooks = sortBooks(books)
        adapter.submit(visibleBooks)

        val empty = visibleBooks.isEmpty()
        list.visibility = if (empty) View.GONE else View.VISIBLE
        hint.visibility = if (empty) View.VISIBLE else View.GONE
        hint.text = when {
            query.isNotEmpty() -> "没有找到名字里带「$query」的书"
            comicTab -> "还没有漫画。\n点右上角「＋ 导入」，选 .cbz / .zip / .pdf，导入后点封面翻看。"
            else -> getString(R.string.hint_stage0)
        }

        updateTabs()
        updateFooterInfo(all)
        updateSelectionInfo()
    }

    private fun sortBooks(books: List<File>): List<File> = when (settings.shelfSort) {
        SORT_NAME -> books.sortedBy { it.nameWithoutExtension.lowercase() }
        SORT_ADDED -> books.sortedByDescending { it.lastModified() }
        else -> books.sortedByDescending {
            // 从没读过的书按导入时间顶上来，读过的按最近阅读时间
            meta.lastRead(it.name).takeIf { t -> t > 0 } ?: it.lastModified()
        }
    }

    private fun updateTabs() {
        tabNovel.setTextColor(if (comicTab) TAB_IDLE else Color.WHITE)
        tabNovel.typeface = if (comicTab) null else android.graphics.Typeface.DEFAULT_BOLD
        tabComic.setTextColor(if (comicTab) Color.WHITE else TAB_IDLE)
        tabComic.typeface = if (comicTab) android.graphics.Typeface.DEFAULT_BOLD else null
    }

    private fun updateFooterInfo(all: List<File>) {
        val used = repo.totalBytes()
        subtitle.text = "${all.size} 本 · 已用 ${formatSize(used)} / 20 GB"
    }

    private fun switchTab(comic: Boolean) {
        if (comicTab == comic) return
        comicTab = comic
        if (selectionMode) exitSelection()
        renderShelf()
    }

    // ---------- 搜索 / 排序 / 视图 ----------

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
            renderShelf()
        }
    }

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

    // ---------- 多选 ----------

    private fun enterSelection(bookId: String) {
        selectionMode = true
        selected.clear()
        selected.add(bookId)
        if (searchOpen) toggleSearch(false)
        selectionBar.visibility = View.VISIBLE
        updateSelectionInfo()
        adapter.notifyDataSetChanged()
    }

    private fun toggleSelection(bookId: String) {
        if (!selected.remove(bookId)) selected.add(bookId)
        if (selected.isEmpty()) exitSelection() else {
            updateSelectionInfo()
            adapter.notifyDataSetChanged()
        }
    }

    private fun exitSelection() {
        selectionMode = false
        selected.clear()
        selectionBar.visibility = View.GONE
        adapter.notifyDataSetChanged()
    }

    private fun updateSelectionInfo() {
        selectionInfo.text = "已选 ${selected.size} 本"
    }

    private fun deleteSelected() {
        val targets = visibleBooks.filter { selected.contains(it.name) }
        if (targets.isEmpty()) return
        AlertDialog.Builder(this)
            .setTitle("删除选中的 ${targets.size} 本？")
            .setMessage("书会从书架移除，对应的阅读进度、段评和排版记忆也会一起删掉。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                var ok = 0
                targets.forEach { file ->
                    if (repo.delete(file)) {
                        settings.clearProgress(file.name)
                        store.clear(file.name)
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

    // ---------- 打开书 ----------

    private fun openBook(file: File) {
        meta.touchRead(file.name)
        val isComic = file.extension.lowercase() in BookRepository.COMIC_EXT
        val target = if (isComic) ComicActivity::class.java else ReaderActivity::class.java
        startActivity(Intent(this, target).apply {
            putExtra(ReaderActivity.EXTRA_PATH, file.absolutePath)
        })
    }

    // ---------- 导入 ----------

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
        if (requestCode != REQUEST_IMPORT || resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return
        var name = displayName(uri) ?: "导入的书.txt"
        if (!name.contains('.')) name = "$name.txt"

        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext !in BookRepository.SUPPORTED) {
            Toast.makeText(this, "支持 TXT / EPUB / CBZ / ZIP / PDF，这个文件读不了", Toast.LENGTH_LONG).show()
            return
        }

        // 先按文件大小预判，避免拷到一半撑爆存储
        val size = displaySize(uri) ?: 0L
        val used = repo.totalBytes()
        if (size > 0 && used + size > BookRepository.MAX_STORAGE) {
            showStorageFullDialog(size, used)
            return
        }

        Toast.makeText(this, "正在导入…", Toast.LENGTH_SHORT).show()
        Thread {
            val saved = try {
                repo.import(this, uri, name)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (saved != null) {
                    // 兜底：文件管理器没给大小导致预判失效时，拷完再核一次
                    if (repo.totalBytes() > BookRepository.MAX_STORAGE) {
                        repo.delete(saved)
                        showStorageFullDialog(saved.length(), repo.totalBytes())
                        return@runOnUiThread
                    }
                    comicTab = saved.extension.lowercase() in BookRepository.COMIC_EXT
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
            .setMessage(
                "这本要占 ${formatSize(incoming)}，书库已用 ${formatSize(used)}，上限 20 GB。\n\n" +
                    "可以先删掉不看的书，或清理解压缓存，再回来导入。"
            )
            .setNegativeButton("知道了", null)
            .setPositiveButton("去清理") { _, _ -> showStorageDialog() }
            .show()
    }

    private fun showStorageDialog() {
        val used = repo.totalBytes()
        val cache = comicCacheSize()
        AlertDialog.Builder(this)
            .setTitle("存储空间")
            .setMessage(
                "书库：${formatSize(used)} / 20 GB\n" +
                    "漫画解压缓存：${formatSize(cache)}\n\n" +
                    "清理缓存不会删书，下次打开漫画会自动重新解压。"
            )
            .setNegativeButton("关闭", null)
            .setPositiveButton("清理缓存") { _, _ ->
                val freed = clearComicCache()
                Toast.makeText(this, "已清理 ${formatSize(freed)}", Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun comicCacheSize(): Long = try {
        (cacheDir.listFiles() ?: emptyArray())
            .filter { it.name.startsWith("comic_") }
            .sumOf { dirSize(it) }
    } catch (e: Exception) {
        0L
    }

    private fun clearComicCache(): Long {
        val dirs = (cacheDir.listFiles() ?: emptyArray()).filter { it.name.startsWith("comic_") }
        val freed = dirs.sumOf { dirSize(it) }
        dirs.forEach { it.deleteRecursively() }
        return freed
    }

    private fun dirSize(dir: File): Long = try {
        dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    } catch (e: Exception) {
        0L
    }

    private fun displayName(uri: Uri): String? {
        val cursor = contentResolver.query(uri, null, null, null, null) ?: return null
        cursor.use {
            val index = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && it.moveToFirst()) return it.getString(index)
        }
        return null
    }

    private fun displaySize(uri: Uri): Long? {
        val cursor = contentResolver.query(uri, null, null, null, null) ?: return null
        cursor.use {
            val index = it.getColumnIndex(OpenableColumns.SIZE)
            if (index >= 0 && it.moveToFirst() && !it.isNull(index)) return it.getLong(index)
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

    // ---------- Adapter ----------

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

        fun submit(newItems: List<File>) {
            items = newItems
            notifyDataSetChanged()
        }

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
                    val percent = ((done + 1) * 100 / total).coerceIn(0, 100)
                    holder.progress.text = "$percent%"
                    holder.progress.visibility = View.VISIBLE
                } else {
                    holder.progress.visibility = View.GONE
                }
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

    companion object {
        private const val REQUEST_IMPORT = 1001
        private const val VIEW_SPINE = 0
        private const val VIEW_GRID = 1
        private const val SORT_RECENT = 0
        private const val SORT_NAME = 1
        private const val SORT_ADDED = 2
        private val TAB_IDLE = Color.parseColor("#A8B8AC")
        private val COLORS = listOf(
            "#3E6B5B", "#8C4A3F", "#3E5C8C", "#7A6A3A", "#5A4A6E", "#466B70"
        ).map { Color.parseColor(it) }
    }
}
