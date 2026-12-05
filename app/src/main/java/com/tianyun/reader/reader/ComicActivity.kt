package com.tianyun.reader.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.pdf.PdfRenderer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.util.LruCache
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.tianyun.reader.R
import com.tianyun.reader.data.BookMetaStore
import com.tianyun.reader.data.BookParser
import com.tianyun.reader.data.ReadSettings
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs

/**
 * 漫画阅读器：6 种模式 + 手势分区 + 滤镜 + PDF。
 *
 * 设计参考（见 docs/STAGE4-DESIGN.md §2）：
 * - 6 种模式、每本书独立记忆 ← Mihon
 * - 左/中/右三分区手势，RTL 自动镜像 ← Mihon / 哔哩哔哩漫画
 * - 原图/灰度/反色滤镜 ← Mihon
 * - PDF 用系统 PdfRenderer（零第三方依赖），能力对标 KOReader
 */
class ComicActivity : AppCompatActivity() {

    private lateinit var settings: ReadSettings
    private lateinit var meta: BookMetaStore
    private lateinit var list: RecyclerView
    private lateinit var loading: TextView
    private lateinit var countLabel: TextView
    private lateinit var header: View
    private lateinit var tip: TextView

    private var adapter: ComicAdapter? = null
    private var provider: PageProvider? = null
    private val snapHelper = PagerSnapHelper()
    private var bookId = ""
    private var mode = MODE_LTR
    private var filter = FILTER_NONE
    private var restored = false
    private var loadToken = 0
    private var chromeVisible = true
    private var downX = 0f
    private var downY = 0f
    private val touchSlop by lazy { ViewConfiguration.get(this).scaledTouchSlop }
    private val main = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_comic)

        val path = intent.getStringExtra(EXTRA_PATH)
        if (path == null) { finish(); return }
        val book = File(path)
        if (!book.exists()) { finish(); return }

        bookId = book.name
        settings = ReadSettings(this)
        meta = BookMetaStore(this)
        meta.touchRead(bookId)
        mode = keyToMode(settings.comicMode(bookId))
        filter = settings.comicFilter(bookId)

        loading = findViewById(R.id.comicLoading)
        countLabel = findViewById(R.id.comicCount)
        header = findViewById(R.id.comicHeader)
        tip = findViewById(R.id.comicTip)
        findViewById<TextView>(R.id.comicTitle).text = book.nameWithoutExtension
        findViewById<View>(R.id.comicBack).setOnClickListener { finish() }
        findViewById<View>(R.id.comicMode).setOnClickListener { showModeDialog() }
        findViewById<View>(R.id.comicFilter).setOnClickListener { showFilterDialog() }

        list = findViewById(R.id.comicList)
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) = updateCount()
        })

        val token = ++loadToken
        Thread {
            val loaded: PageProvider? = try {
                if (book.extension.equals("pdf", true)) {
                    PdfPageProvider(book)
                } else {
                    val result = BookParser.parse(book, cacheDir)
                    if (result.imageFiles.isEmpty()) null else ZipPageProvider(result.imageFiles)
                }
            } catch (e: Exception) {
                null
            }
            main.post {
                if (token != loadToken || isFinishing || isDestroyed) {
                    loaded?.shutdown()
                    return@post
                }
                if (loaded == null) {
                    loading.text = "没有找到可显示的页面\n（PDF 损坏或压缩包里没有图片）"
                    countLabel.text = ""
                    return@post
                }
                provider = loaded
                loading.visibility = View.GONE
                applyMode(settings.progress(bookId))
            }
        }.start()
    }

    // ---------- 模式与滤镜 ----------

    /** 重建布局管理器 + 适配器，并停在指定页（切换模式不丢位置） */
    private fun applyMode(targetPage: Int) {
        val p = provider ?: return
        val lm = LinearLayoutManager(this).apply {
            orientation = if (mode == MODE_VERTICAL || mode == MODE_WEBTOON) {
                RecyclerView.VERTICAL
            } else {
                RecyclerView.HORIZONTAL
            }
            // RTL：数据顺序不变，靠 reverseLayout 让第 1 页出现在最右，向左翻即向后读
            reverseLayout = mode == MODE_RTL || mode == MODE_DOUBLE_RTL
            stackFromEnd = reverseLayout
        }
        list.layoutManager = lm

        adapter?.shutdown()
        val newAdapter = ComicAdapter(p, mode, filter)
        adapter = newAdapter
        list.adapter = newAdapter

        if (mode == MODE_WEBTOON) {
            snapHelper.attachToRecyclerView(null)
        } else {
            snapHelper.attachToRecyclerView(list)
        }

        list.post {
            val pos = if (isDoubleMode()) targetPage / 2 else targetPage
            lm.scrollToPositionWithOffset(pos.coerceIn(0, (newAdapter.itemCount - 1).coerceAtLeast(0)), 0)
            restored = true
            updateCount()
        }
        tip.visibility = if (chromeVisible) View.VISIBLE else View.GONE
    }

    private fun showModeDialog() {
        val labels = arrayOf("左 → 右翻页", "右 → 左翻页", "上下翻页", "条漫连续滚动", "双页（左 → 右）", "双页（右 → 左）")
        val keys = arrayOf(MODE_LTR, MODE_RTL, MODE_VERTICAL, MODE_WEBTOON, MODE_DOUBLE, MODE_DOUBLE_RTL)
        val checked = keys.indexOf(mode).coerceAtLeast(0)
        var picked = mode
        AlertDialog.Builder(this)
            .setTitle("阅读模式")
            // 点选项只选中不关闭，选完再决定"只改这本"还是"以后所有漫画都这样"
            .setSingleChoiceItems(labels, checked) { _, which -> picked = keys[which] }
            .setNegativeButton("取消", null)
            .setPositiveButton("仅本书") { _, _ ->
                if (mode != picked) {
                    val page = currentPage()
                    mode = picked
                    settings.setComicMode(bookId, modeKey(mode))
                    applyMode(page)
                }
            }
            .setNeutralButton("设为默认") { _, _ ->
                if (mode != picked) {
                    val page = currentPage()
                    mode = picked
                    settings.setComicMode(bookId, modeKey(mode))
                    applyMode(page)
                }
                settings.setComicDefaultMode(modeKey(mode))
                toast("已设为所有漫画的默认模式，新书打开就是你选的这个")
            }
            .show()
    }

    private fun showFilterDialog() {
        val labels = arrayOf("原图", "灰度", "反色")
        var picked = filter
        AlertDialog.Builder(this)
            .setTitle("滤镜")
            .setSingleChoiceItems(labels, filter) { _, which -> picked = which }
            .setNegativeButton("取消", null)
            .setPositiveButton("仅本书") { _, _ ->
                filter = picked
                settings.setComicFilter(bookId, filter)
                adapter?.setFilter(filter)
            }
            .setNeutralButton("设为默认") { _, _ ->
                filter = picked
                settings.setComicFilter(bookId, filter)
                settings.setComicDefaultFilter(filter)
                adapter?.setFilter(filter)
                toast("已设为所有漫画的默认滤镜")
            }
            .show()
    }

    private fun toast(text: String) =
        android.widget.Toast.makeText(this, text, android.widget.Toast.LENGTH_SHORT).show()

    // ---------- 手势 ----------

    private fun handleTap(x: Float, width: Int) {
        if (width <= 0) return
        val fraction = x / width
        val rtl = mode == MODE_RTL || mode == MODE_DOUBLE_RTL
        when {
            fraction < 0.32f -> turnPage(if (rtl) 1 else -1)
            fraction > 0.68f -> turnPage(if (rtl) -1 else 1)
            else -> toggleChrome()
        }
    }

    private fun turnPage(delta: Int) {
        if (mode == MODE_WEBTOON) {
            // 条漫没有"页"，按屏高 2/3 滚动
            list.smoothScrollBy(0, delta * list.height * 2 / 3)
            return
        }
        val lm = list.layoutManager as? LinearLayoutManager ?: return
        val current = lm.findFirstVisibleItemPosition()
        val max = (adapter?.itemCount ?: 1) - 1
        val target = (current + delta).coerceIn(0, max.coerceAtLeast(0))
        if (target != current) list.smoothScrollToPosition(target)
    }

    private fun toggleChrome() {
        chromeVisible = !chromeVisible
        val state = if (chromeVisible) View.VISIBLE else View.GONE
        header.visibility = state
        tip.visibility = state
        if (chromeVisible) updateCount()
    }

    // ---------- 进度 ----------

    private fun isDoubleMode() = mode == MODE_DOUBLE || mode == MODE_DOUBLE_RTL

    private fun currentPage(): Int {
        val lm = list.layoutManager as? LinearLayoutManager ?: return 0
        val pos = lm.findFirstVisibleItemPosition().coerceAtLeast(0)
        return if (isDoubleMode()) pos * 2 else pos
    }

    private fun updateCount() {
        val p = provider ?: return
        if (p.count <= 0) return
        val page = currentPage()
        countLabel.text = if (isDoubleMode()) {
            val second = (page + 2).coerceAtMost(p.count)
            "${(page + 1).coerceAtMost(p.count)}-$second / ${p.count} 页 · ${modeName(mode)}"
        } else {
            "${(page + 1).coerceAtMost(p.count)} / ${p.count} 页 · ${modeName(mode)}"
        }
    }

    override fun onStop() {
        super.onStop()
        val p = provider ?: return
        if (!restored || p.count <= 0) return
        settings.saveProgress(bookId, currentPage().coerceIn(0, p.count - 1))
        settings.saveProgressTotal(bookId, p.count)
    }

    override fun onDestroy() {
        super.onDestroy()
        loadToken++
        adapter?.shutdown()
        provider?.shutdown()
    }

    // ---------- 适配器 ----------

    /** 页面 ViewHolder：单页/条漫只有 image，双页模式再用 image2 */
    private class ComicVH(view: View) : RecyclerView.ViewHolder(view) {
        val image: ImageView = view.findViewById(R.id.comicPage)
        val image2: ImageView? = view.findViewById(R.id.comicPage2)
    }

    private inner class ComicAdapter(
        private val provider: PageProvider,
        private val mode: Int,
        filterIndex: Int
    ) : RecyclerView.Adapter<ComicVH>() {

        private val pool = Executors.newFixedThreadPool(2)
        private val cache = object : LruCache<Int, Bitmap>((Runtime.getRuntime().maxMemory() / 5).toInt()) {
            override fun sizeOf(key: Int, value: Bitmap): Int = value.byteCount
        }
        private var filterObj: ColorMatrixColorFilter? = colorFilterFor(filterIndex)
        private val targetW = resources.displayMetrics.widthPixels
        private val targetH = resources.displayMetrics.heightPixels
        private val double = mode == MODE_DOUBLE || mode == MODE_DOUBLE_RTL

        fun setFilter(index: Int) {
            filterObj = colorFilterFor(index)
            notifyDataSetChanged()
        }
        override fun getItemViewType(position: Int): Int = when {
            mode == MODE_WEBTOON -> TYPE_WEBTOON
            double -> TYPE_DOUBLE
            else -> TYPE_PAGE
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ComicVH {
            val layout = when (viewType) {
                TYPE_WEBTOON -> R.layout.item_comic_webtoon
                TYPE_DOUBLE -> R.layout.item_comic_double
                else -> R.layout.item_comic_page
            }
            val view = LayoutInflater.from(parent.context).inflate(layout, parent, false)
            // 返回 false 不消费事件，滚动照常；只有「按下和抬起几乎同一点」才算单击，
            // 否则滑完一动手指就误触翻页
            view.setOnTouchListener { v, event ->
                when (event.action) {
                    MotionEvent.ACTION_DOWN -> {
                        downX = event.x
                        downY = event.y
                    }
                    MotionEvent.ACTION_UP -> {
                        if (abs(event.x - downX) < touchSlop && abs(event.y - downY) < touchSlop) {
                            handleTap(event.x, v.width)
                        }
                    }
                }
                false
            }
            return ComicVH(view)
        }

        override fun getItemCount(): Int = if (double) (provider.count + 1) / 2 else provider.count

        override fun onBindViewHolder(holder: ComicVH, position: Int) {
            if (double) {
                val a = position * 2
                val b = a + 1
                val left = if (mode == MODE_DOUBLE_RTL) b else a
                val right = if (mode == MODE_DOUBLE_RTL) a else b
                bindInto(holder.image, left)
                val iv2 = holder.image2 ?: return
                if (right < provider.count) {
                    iv2.visibility = View.VISIBLE
                    bindInto(iv2, right)
                } else {
                    iv2.visibility = View.INVISIBLE
                    iv2.setImageDrawable(null)
                }
            } else {
                holder.image2?.visibility = View.GONE
                bindInto(holder.image, position)
            }
        }

        private fun bindInto(iv: ImageView, index: Int) {
            if (index < 0 || index >= provider.count) {
                iv.setImageDrawable(null)
                return
            }
            iv.tag = index
            val cached = cache.get(index)
            if (cached != null && !cached.isRecycled) {
                iv.setImageBitmap(cached)
                iv.colorFilter = filterObj
                return
            }
            iv.setImageDrawable(null)
            runCatching {
                pool.execute {
                    val bitmap = provider.load(index, targetW, targetH)
                    if (bitmap != null) cache.put(index, bitmap)
                    main.post {
                        // tag 判定：快速滑动时旧任务回来也不会画错页
                        if (iv.tag == index && bitmap != null && !bitmap.isRecycled) {
                            iv.setImageBitmap(bitmap)
                            iv.colorFilter = filterObj
                        }
                    }
                }
            }
        }

        fun shutdown() {
            pool.shutdownNow()
            cache.evictAll()
        }
    }

    // ---------- 页源 ----------

    private interface PageProvider {
        val count: Int
        fun load(index: Int, reqW: Int, reqH: Int): Bitmap?
        fun shutdown()
    }

    private class ZipPageProvider(private val images: List<File>) : PageProvider {
        override val count: Int get() = images.size

        override fun load(index: Int, reqW: Int, reqH: Int): Bitmap? {
            if (index !in images.indices) return null
            return decodeSampled(images[index].absolutePath, reqW, reqH)
        }

        override fun shutdown() = Unit

        /** 按屏幕大小做降采样：1800×2600 的扫描图直接全解码会吃掉几十 MB 内存 */
        private fun decodeSampled(path: String, reqW: Int, reqH: Int): Bitmap? {
            return try {
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(path, bounds)
                if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
                var sample = 1
                while (bounds.outWidth / (sample * 2) >= reqW && bounds.outHeight / (sample * 2) >= reqH) {
                    sample *= 2
                }
                BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
            } catch (e: OutOfMemoryError) {
                null
            } catch (e: Exception) {
                null
            }
        }
    }

    /** PDF：系统 PdfRenderer 渲染，PdfRenderer 不是线程安全的，渲染必须串行 */
    private class PdfPageProvider(file: File) : PageProvider {
        private val pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        private val renderer = PdfRenderer(pfd)
        override val count: Int = renderer.pageCount

        override fun load(index: Int, reqW: Int, reqH: Int): Bitmap? = synchronized(this) {
            if (index < 0 || index >= count) return null
            try {
                val page = renderer.openPage(index)
                val width = reqW.coerceIn(1, 4096)
                val scale = if (page.width > 0) width.toFloat() / page.width else 1f
                val height = (page.height * scale).toInt().coerceIn(1, 8192)
                val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                // PDF 背景是透明的，不填白在深色背景上会看不见字
                bitmap.eraseColor(Color.WHITE)
                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                page.close()
                bitmap
            } catch (e: OutOfMemoryError) {
                null
            } catch (e: Exception) {
                null
            }
        }

        override fun shutdown() {
            runCatching { renderer.close() }
            runCatching { pfd.close() }
        }
    }

    companion object {
        const val EXTRA_PATH = "book_path"

        private const val TYPE_PAGE = 0
        private const val TYPE_WEBTOON = 1
        private const val TYPE_DOUBLE = 2

        private const val MODE_LTR = 0
        private const val MODE_RTL = 1
        private const val MODE_VERTICAL = 2
        private const val MODE_WEBTOON = 3
        private const val MODE_DOUBLE = 4
        private const val MODE_DOUBLE_RTL = 5

        private const val FILTER_NONE = 0
        private const val FILTER_GRAY = 1
        private const val FILTER_INVERT = 2

        private fun modeKey(mode: Int): String = when (mode) {
            MODE_RTL -> "rtl"
            MODE_VERTICAL -> "vertical"
            MODE_WEBTOON -> "webtoon"
            MODE_DOUBLE -> "double"
            MODE_DOUBLE_RTL -> "double_rtl"
            else -> "ltr"
        }

        private fun keyToMode(key: String): Int = when (key) {
            "rtl" -> MODE_RTL
            "vertical" -> MODE_VERTICAL
            "webtoon" -> MODE_WEBTOON
            "double" -> MODE_DOUBLE
            "double_rtl" -> MODE_DOUBLE_RTL
            else -> MODE_LTR
        }

        private fun modeName(mode: Int): String = when (mode) {
            MODE_RTL -> "右→左"
            MODE_VERTICAL -> "上下"
            MODE_WEBTOON -> "条漫"
            MODE_DOUBLE -> "双页"
            MODE_DOUBLE_RTL -> "双页右→左"
            else -> "左→右"
        }

        private fun colorFilterFor(index: Int): ColorMatrixColorFilter? = when (index) {
            FILTER_GRAY -> ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
            FILTER_INVERT -> ColorMatrixColorFilter(ColorMatrix(
                floatArrayOf(
                    -1f, 0f, 0f, 0f, 255f,
                    0f, -1f, 0f, 0f, 255f,
                    0f, 0f, -1f, 0f, 255f,
                    0f, 0f, 0f, 1f, 0f
                )
            ))
            else -> null
        }
    }
}
