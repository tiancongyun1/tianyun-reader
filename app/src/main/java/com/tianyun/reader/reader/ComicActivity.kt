package com.tianyun.reader.reader

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.PagerSnapHelper
import androidx.recyclerview.widget.RecyclerView
import com.tianyun.reader.R
import com.tianyun.reader.data.BookParser
import com.tianyun.reader.data.ReadSettings
import java.io.File
import java.util.concurrent.Executors

/** 漫画阅读：CBZ/ZIP 图片逐页翻，按屏幕尺寸采样解码，避免大图 OOM */
class ComicActivity : AppCompatActivity() {

    private lateinit var settings: ReadSettings
    private lateinit var list: RecyclerView
    private lateinit var loading: TextView
    private lateinit var countLabel: TextView
    private lateinit var layoutManager: LinearLayoutManager
    private var bookId = ""
    private var pageCount = 0
    private var adapter: ComicAdapter? = null
    private var restored = false
    private var loadToken = 0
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
        loading = findViewById(R.id.comicLoading)
        countLabel = findViewById(R.id.comicCount)
        findViewById<TextView>(R.id.comicTitle).text = book.nameWithoutExtension
        findViewById<TextView>(R.id.comicBack).setOnClickListener { finish() }

        list = findViewById(R.id.comicList)
        layoutManager = LinearLayoutManager(this)
        list.layoutManager = layoutManager
        PagerSnapHelper().attachToRecyclerView(list)
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) {
                updateCountLabel()
            }
        })

        val token = ++loadToken
        Thread {
            val result = try {
                BookParser.parse(book, cacheDir)
            } catch (e: Exception) {
                BookParser.Result(emptyList(), isComic = true, imageFiles = emptyList())
            }
            main.post {
                if (token != loadToken || isFinishing || isDestroyed) return@post
                bindPages(result.imageFiles)
            }
        }.start()
    }

    private fun bindPages(images: List<File>) {
        loading.visibility = View.GONE
        if (images.isEmpty()) {
            loading.visibility = View.VISIBLE
            loading.text = "这个压缩包里没有找到图片"
            countLabel.text = ""
            return
        }
        pageCount = images.size
        val newAdapter = ComicAdapter(images)
        adapter = newAdapter
        list.adapter = newAdapter

        val saved = settings.progress(bookId).coerceIn(0, (pageCount - 1).coerceAtLeast(0))
        list.post {
            if (saved > 0) layoutManager.scrollToPositionWithOffset(saved, 0)
            restored = true
            updateCountLabel()
        }
    }

    private fun updateCountLabel() {
        if (pageCount <= 0) return
        val index = layoutManager.findFirstVisibleItemPosition()
        countLabel.text = if (index >= 0) "${index + 1} / $pageCount" else "共 $pageCount 页"
    }

    override fun onStop() {
        super.onStop()
        if (!restored || pageCount <= 0) return
        val pos = layoutManager.findFirstVisibleItemPosition()
        if (pos >= 0 && pos < pageCount) settings.saveProgress(bookId, pos)
    }

    override fun onDestroy() {
        super.onDestroy()
        loadToken++
        adapter?.shutdown()
    }

    inner class ComicAdapter(private val images: List<File>) : RecyclerView.Adapter<ComicAdapter.VH>() {

        private val pool = Executors.newFixedThreadPool(2)
        private val maxMemory = Runtime.getRuntime().maxMemory()
        private val cache = object : LruCache<String, Bitmap>((maxMemory / 6).toInt()) {
            override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
        }
        private val targetW = resources.displayMetrics.widthPixels
        private val targetH = resources.displayMetrics.heightPixels

        inner class VH(view: View) : RecyclerView.ViewHolder(view) {
            val image: ImageView = view.findViewById(R.id.comicPage)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH = VH(
            LayoutInflater.from(parent.context).inflate(R.layout.item_comic_page, parent, false)
        )

        override fun onBindViewHolder(holder: VH, position: Int) {
            val file = images[position]
            val key = file.absolutePath
            // 用 tag 判定这一格现在该显示哪张图：快速滑动时旧任务回来也不会画错页
            holder.image.tag = key
            holder.image.setImageDrawable(null)

            val cached = cache.get(key)
            if (cached != null) {
                holder.image.setImageBitmap(cached)
                return
            }
            runCatching {
                pool.execute {
                    val bitmap = decodeSampled(key, targetW, targetH)
                    if (bitmap != null) cache.put(key, bitmap)
                    main.post {
                        if (holder.image.tag == key && bitmap != null && !bitmap.isRecycled) {
                            holder.image.setImageBitmap(bitmap)
                        }
                    }
                }
            }
        }

        override fun getItemCount(): Int = images.size

        fun shutdown() {
            pool.shutdownNow()
            cache.evictAll()
        }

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
                cache.evictAll()
                null
            } catch (e: Exception) {
                null
            }
        }
    }

    companion object {
        const val EXTRA_PATH = "book_path"
    }
}
