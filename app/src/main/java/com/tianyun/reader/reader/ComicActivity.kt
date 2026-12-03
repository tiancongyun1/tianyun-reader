package com.tianyun.reader.reader

import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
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
import java.io.File

/** 阶段 2 漫画阅读：CBZ 图片逐页翻，PagerSnapHelper 实现整页吸附 */
class ComicActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_comic)

        val path = intent.getStringExtra(EXTRA_PATH)
        if (path == null) { finish(); return }
        val book = File(path)
        if (!book.exists()) { finish(); return }

        findViewById<TextView>(R.id.comicTitle).text = book.nameWithoutExtension
        findViewById<TextView>(R.id.comicBack).setOnClickListener { finish() }

        val result = BookParser.parse(book, cacheDir)
        val images = result.imageFiles
        findViewById<TextView>(R.id.comicCount).text = "共 ${images.size} 页"

        findViewById<RecyclerView>(R.id.comicList).apply {
            layoutManager = LinearLayoutManager(this@ComicActivity)
            adapter = ComicAdapter(images)
            PagerSnapHelper().attachToRecyclerView(this)
        }
    }

    class ComicAdapter(private val images: List<File>) : RecyclerView.Adapter<ComicAdapter.VH>() {
        class VH(view: View) : RecyclerView.ViewHolder(view) {
            val image: ImageView = view.findViewById(R.id.comicPage)
        }
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH = VH(
            LayoutInflater.from(parent.context).inflate(R.layout.item_comic_page, parent, false)
        )
        override fun onBindViewHolder(holder: VH, position: Int) {
            val path = images[position].absolutePath
            val bitmap = BitmapFactory.decodeFile(path)
            if (bitmap != null) {
                holder.image.setImageBitmap(bitmap)
            } else {
                holder.image.setImageURI(Uri.fromFile(images[position]))
            }
        }
        override fun getItemCount(): Int = images.size
    }

    companion object {
        const val EXTRA_PATH = "book_path"
    }
}
