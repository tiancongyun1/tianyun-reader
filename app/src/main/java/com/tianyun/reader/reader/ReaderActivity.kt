package com.tianyun.reader.reader

import android.os.Bundle
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.tianyun.reader.R
import com.tianyun.reader.data.BookText
import com.tianyun.reader.data.CommentStore
import java.io.File

/** 阶段 1 阅读页：段落列表 + 每段本地段评气泡 */
class ReaderActivity : AppCompatActivity() {

    private lateinit var store: CommentStore
    private lateinit var adapter: ParagraphAdapter
    private var bookId = ""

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
        store = CommentStore(this)

        findViewById<TextView>(R.id.readerTitle).text = book.nameWithoutExtension
        findViewById<TextView>(R.id.readerBack).setOnClickListener { finish() }

        val paragraphs = BookText.split(book)
        adapter = ParagraphAdapter(
            paragraphs = paragraphs,
            counts = store.counts(bookId),
            onBubbleClick = { index -> showComments(index) }
        )

        findViewById<RecyclerView>(R.id.paragraphList).apply {
            layoutManager = LinearLayoutManager(this@ReaderActivity)
            this.adapter = this@ReaderActivity.adapter
        }
    }

    private fun showComments(index: Int) {
        CommentSheet(this, bookId, index, store) {
            adapter.updateCounts(store.counts(bookId))
        }.show()
    }

    companion object {
        const val EXTRA_PATH = "book_path"
    }
}
