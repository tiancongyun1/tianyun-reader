package com.tianyun.reader.reader

import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.tianyun.reader.data.Bookmark
import com.tianyun.reader.data.BookmarkStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 书签面板：列表 + 当前位置加/取消书签。
 *
 * 交互参考：
 * - 微信读书：书签是一个可增可删的列表，点一条回到原处，图标两态（加/取消）
 * - Legado（阅读3）：书签列表带章节名与正文摘要，长按删除
 * - 番茄小说：书签按章节分组显示，"当前页"快捷加书签
 *
 * 这里没做"按章分组"的折叠，因为一本书通常十几条书签，平铺更省一次点击；
 * 每条都带章节名，本身就能看出归属。
 */
class BookmarkSheet(
    context: Context,
    private val bookId: String,
    private val store: BookmarkStore,
    private val total: Int,
    private val current: Int,
    private val chapterTitle: String,
    private val currentPreview: String,
    private val onJump: (Int) -> Unit,
    private val onChanged: () -> Unit
) : BottomSheetDialog(context) {

    private lateinit var listBox: LinearLayout
    private lateinit var countView: TextView
    private lateinit var addButton: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 必须给定高度：面板里用了 weight=1 的滚动区，外层如果是 wrap_content 会被压成 0
        val sheetHeight = (context.resources.displayMetrics.heightPixels * 0.66f)
            .toInt().coerceAtMost(dp(620))

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#FBF7EE"))
            setPadding(dp(20), dp(16), dp(20), dp(18))
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, sheetHeight
            )
        }

        val titleRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(context).apply {
            text = "书签"
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#2E4A36"))
        }
        countView = TextView(context).apply {
            textSize = 12f
            setTextColor(Color.parseColor("#8A7C68"))
            setPadding(dp(10), 0, 0, 0)
        }
        titleRow.addView(title)
        titleRow.addView(countView)
        root.addView(titleRow)

        addButton = TextView(context).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            setPadding(0, dp(11), 0, dp(11))
            setOnClickListener { toggleCurrent() }
        }
        root.addView(
            addButton,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12); bottomMargin = dp(6) }
        )

        listBox = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(context).apply {
            isFillViewport = true
            addView(listBox)
        }
        root.addView(
            scroll,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        )

        setContentView(root)
        render()
    }

    private fun toggleCurrent() {
        if (total <= 0) return
        val added = store.toggle(bookId, current, chapterTitle, currentPreview)
        onChanged()
        render()
        android.widget.Toast.makeText(
            context,
            if (added) "已加书签 · 第 ${current + 1} 段" else "已取消这个位置的书签",
            android.widget.Toast.LENGTH_SHORT
        ).show()
    }

    private fun render() {
        val items = store.list(bookId)
        countView.text = if (items.isEmpty()) "还没有书签" else "共 ${items.size} 条"

        val already = items.any { it.paragraph == current }
        addButton.text = if (already) "✓ 当前位置已在书签里 · 点击取消" else "＋ 把当前位置加为书签"
        addButton.setTextColor(Color.parseColor(if (already) "#2E4A36" else "#FFFFFF"))
        addButton.background = GradientDrawable().apply {
            cornerRadius = 10f * context.resources.displayMetrics.density
            setColor(Color.parseColor(if (already) "#E7EFE6" else "#3E6B5B"))
        }

        listBox.removeAllViews()
        if (items.isEmpty()) {
            listBox.addView(TextView(context).apply {
                text = "读到哪里想记住，就点上面的按钮存一条。\n" +
                    "书签只存在本机，删掉书会一起清掉。"
                textSize = 13f
                setTextColor(Color.parseColor("#9A8C76"))
                setLineSpacing(dp(5).toFloat(), 1f)
                setPadding(0, dp(22), 0, dp(22))
            })
            return
        }

        val format = SimpleDateFormat("MM-dd HH:mm", Locale.getDefault())
        items.forEach { bookmark ->
            listBox.addView(buildRow(bookmark, format))
        }
    }

    private fun buildRow(bookmark: Bookmark, format: SimpleDateFormat): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(11), dp(12), dp(11))
            background = GradientDrawable().apply {
                cornerRadius = 10f * context.resources.displayMetrics.density
                setColor(Color.parseColor("#F3EDE0"))
            }
            setOnClickListener {
                onJump(bookmark.paragraph)
                dismiss()
            }
            setOnLongClickListener {
                confirmDelete(bookmark)
                true
            }
        }

        val head = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val chapter = TextView(context).apply {
            text = bookmark.chapter.ifBlank { "第 ${bookmark.paragraph + 1} 段" }
            textSize = 12f
            setTextColor(Color.parseColor("#8A6A3F"))
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val percent = TextView(context).apply {
            val p = if (total > 1) (bookmark.paragraph + 1) * 100 / total else 0
            text = "$p%"
            textSize = 12f
            setTextColor(Color.parseColor("#B0A38E"))
        }
        head.addView(
            chapter,
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        )
        head.addView(percent)

        val preview = TextView(context).apply {
            text = bookmark.preview.ifBlank { "（这一段没有正文）" }
            textSize = 13.5f
            setTextColor(Color.parseColor("#3A3226"))
            maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
            setLineSpacing(dp(3).toFloat(), 1f)
            setPadding(0, dp(5), 0, 0)
        }

        val time = TextView(context).apply {
            text = format.format(Date(bookmark.time))
            textSize = 11f
            setTextColor(Color.parseColor("#B0A38E"))
            setPadding(0, dp(5), 0, 0)
        }

        row.addView(head)
        row.addView(preview)
        row.addView(time)

        val params = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) }
        row.layoutParams = params
        return row
    }

    private fun confirmDelete(bookmark: Bookmark) {
        AlertDialog.Builder(context)
            .setTitle("删除这条书签？")
            .setMessage(bookmark.preview.take(40))
            .setNegativeButton("取消", null)
            .setPositiveButton("删除") { _, _ ->
                store.remove(bookId, bookmark.id)
                onChanged()
                render()
            }
            .show()
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()
}
