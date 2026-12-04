package com.tianyun.reader

import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import com.tianyun.reader.data.BookRepository
import com.tianyun.reader.data.CommentStore
import com.tianyun.reader.data.ReadSettings
import com.tianyun.reader.reader.ComicActivity
import com.tianyun.reader.reader.ReaderActivity
import java.io.File

/** 书架：真实书籍导入 + 阅读入口；没有书时保留示例书脊 */
class MainActivity : AppCompatActivity() {

    private lateinit var repo: BookRepository
    private lateinit var store: CommentStore
    private lateinit var settings: ReadSettings
    private lateinit var shelf: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        repo = BookRepository(this)
        store = CommentStore(this)
        settings = ReadSettings(this)
        shelf = findViewById(R.id.shelfRow)
        findViewById<TextView>(R.id.importButton).setOnClickListener { pickFile() }
        renderShelf()
    }

    override fun onResume() {
        super.onResume()
        if (::shelf.isInitialized) renderShelf()
    }

    private fun renderShelf() {
        shelf.removeAllViews()
        val books = repo.listBooks()
        if (books.isEmpty()) {
            DEMOS.forEach { (name, color) -> shelf.addView(buildSpine(name, color, null)) }
        } else {
            books.forEach { file ->
                shelf.addView(buildSpine(file.nameWithoutExtension, colorFor(file.name), file))
            }
        }
    }

    /** 造一个立体书脊：彩色书壳 + 阴影 + 书名 */
    private fun buildSpine(title: String, color: Int, file: File?): View {
        val ctx = this
        val width = dp(64)
        val height = dp(196)

        val wrapper = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(width, height).apply {
                setMargins(dp(6), dp(16), dp(6), dp(6))
            }
            gravity = Gravity.CENTER_HORIZONTAL
            background = resources.getDrawable(R.drawable.bg_book_spine, theme)
        }

        val cover = ImageView(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(width - dp(10), height - dp(44))
            setImageDrawable(resources.getDrawable(R.drawable.bg_book_cover, theme))
            setColorFilter(color)
            scaleType = ImageView.ScaleType.FIT_XY
        }

        val label = TextView(ctx).apply {
            text = title
            textSize = 13f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            // 书名长的很常见，限制两行 + 省略号，否则会被裁成半截字
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            layoutParams = LinearLayout.LayoutParams(width - dp(6), dp(34))
        }

        wrapper.addView(cover)
        wrapper.addView(label)
        wrapper.setOnClickListener {
            if (file != null) {
                val isComic = file.extension.lowercase() in setOf("cbz", "zip")
                val target = if (isComic) ComicActivity::class.java else ReaderActivity::class.java
                val intent = Intent(ctx, target).apply {
                    putExtra(ReaderActivity.EXTRA_PATH, file.absolutePath)
                }
                startActivity(intent)
            } else {
                Toast.makeText(ctx, "点右上角「＋导入」放书进来就能读啦", Toast.LENGTH_SHORT).show()
            }
        }
        if (file != null) {
            // 长按删书：之前没有任何删除入口，导入错了只能重装 App
            wrapper.setOnLongClickListener {
                confirmDelete(file)
                true
            }
        }
        return wrapper
    }

    private fun confirmDelete(file: File) {
        val name = file.nameWithoutExtension
        AlertDialog.Builder(this)
            .setTitle("删除《$name》？")
            .setMessage("书会从书架上移除，这本书的阅读进度和段评也会一起删掉。")
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                val ok = repo.delete(file)
                if (ok) {
                    settings.clearProgress(file.name)
                    store.clear(file.name)
                    Toast.makeText(this, "已删除《$name》", Toast.LENGTH_SHORT).show()
                    renderShelf()
                } else {
                    Toast.makeText(this, "删除失败，请重试", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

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
        // 某些文件管理器给不出带后缀的名字，按纯文本处理，否则会被判成不支持的格式
        if (!name.contains('.')) name = "$name.txt"

        val ext = name.substringAfterLast('.', "").lowercase()
        if (ext !in BookRepository.SUPPORTED) {
            Toast.makeText(this, "暂时只支持 TXT / EPUB / CBZ（zip），这个文件读不了", Toast.LENGTH_LONG).show()
            return
        }

        // 复制大文件可能要好几秒，放后台做，别让界面卡住
        Toast.makeText(this, "正在导入…", Toast.LENGTH_SHORT).show()
        Thread {
            val saved = try {
                repo.import(this, uri, name)
            } catch (e: Exception) {
                null
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                Toast.makeText(
                    this,
                    if (saved != null) "已导入《${saved.nameWithoutExtension}》" else "导入失败，请换一本书试试",
                    Toast.LENGTH_SHORT
                ).show()
                renderShelf()
            }
        }.start()
    }

    private fun displayName(uri: Uri): String? {
        val cursor = contentResolver.query(uri, null, null, null, null) ?: return null
        cursor.use {
            val index = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index >= 0 && it.moveToFirst()) return it.getString(index)
        }
        return null
    }

    private fun colorFor(name: String): Int = COLORS[Math.abs(name.hashCode()) % COLORS.size]

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val REQUEST_IMPORT = 1001
        private val COLORS = listOf(
            "#3E6B5B", "#8C4A3F", "#3E5C8C", "#7A6A3A", "#5A4A6E", "#466B70"
        ).map { Color.parseColor(it) }
        private val DEMOS = listOf(
            "三体" to COLORS[0], "百年孤独" to COLORS[1], "小王子" to COLORS[2],
            "围城" to COLORS[3], "论语" to COLORS[4], "边城" to COLORS[5]
        )
    }
}
