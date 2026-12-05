package com.tianyun.reader.reader

import android.app.AlertDialog
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.tianyun.reader.R

/** 每个段落一个卡片：正文 + 右下角段评气泡，样式可由阅读设置动态调整 */
class ParagraphAdapter(
    private val paragraphs: List<String>,
    private var counts: Map<Int, Int>,
    private val onBubbleClick: (Int) -> Unit,
    private val onTextClick: () -> Unit = {},
    private val onExplainClick: (String) -> Unit = {},
    private val onBookmarkClick: (Int) -> Unit = {},
    bookmarks: Set<Int> = emptySet()
) : RecyclerView.Adapter<ParagraphAdapter.ViewHolder>() {

    /** 已加书签的段落下标：正文左侧画一条金色竖线，长按菜单里显示"取消书签" */
    private var marked: Set<Int> = bookmarks

    private var textSize = 16f
    private var lineSpacing = 4
    private var textColor = 0xFF2B2620.toInt()
    private var bubbleBg = 0xFFEDE2CC.toInt()
    private var bubbleTextColor = 0xFF8C6A3F.toInt()
    private var typeface: Typeface? = null

    fun updateCounts(newCounts: Map<Int, Int>) {
        counts = newCounts
        notifyDataSetChanged()
    }

    fun updateBookmarks(newMarked: Set<Int>) {
        if (newMarked == marked) return
        marked = newMarked
        notifyDataSetChanged()
    }

    fun applyStyle(
        size: Float,
        spacing: Int,
        color: Int,
        bubbleBackground: Int,
        bubbleText: Int,
        tf: Typeface?
    ) {
        textSize = size
        lineSpacing = spacing
        textColor = color
        bubbleBg = bubbleBackground
        bubbleTextColor = bubbleText
        typeface = tf
        notifyDataSetChanged()
    }

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val text: TextView = view.findViewById(R.id.paragraphText)
        val bubble: TextView = view.findViewById(R.id.commentBubble)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder =
        ViewHolder(
            LayoutInflater.from(parent.context)
                .inflate(R.layout.item_paragraph, parent, false)
        )

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.text.text = paragraphs[position]
        holder.text.textSize = textSize
        holder.text.setLineSpacing(lineSpacing.toFloat(), 1f)
        holder.text.setTextColor(textColor)
        // 必须显式回落，否则从「霞鹜文楷」切回「系统」时，复用的条目还留着旧字体
        holder.text.typeface = typeface ?: Typeface.DEFAULT

        // 书签标记：加过书签的段落左侧画一条金线，并向右让出一点位置避免压字
        val hasBookmark = position in marked
        if (hasBookmark) {
            holder.text.setBackgroundResource(R.drawable.bg_bookmark_mark)
            holder.text.setPadding(dp(holder, 11), 0, 0, 0)
        } else {
            holder.text.background = null
            holder.text.setPadding(0, 0, 0, 0)
        }

        // 没写过的段落不显示气泡（用户定位是"私人想法记录"，干净优先）；
        // 写入口保留在长按菜单的「写段评」，功能没少
        val count = counts[position] ?: 0
        holder.bubble.visibility = if (count > 0) View.VISIBLE else View.GONE
        if (count > 0) {
            holder.bubble.text = "评 $count"
            holder.bubble.setTextColor(bubbleTextColor)
            holder.bubble.background = roundedBubble(holder, bubbleBg)
            holder.bubble.setOnClickListener { onBubbleClick(position) }
        }
        // 单击正文 = 唤出/收起顶栏与底部工具栏（微信读书、番茄小说都是这个交互）
        holder.text.setOnClickListener { onTextClick() }
        // 长按给三个明确入口：段评 / 解释生词 / 书签（不偷偷替换原功能）
        holder.text.setOnLongClickListener {
            val bookmarked = position in marked
            val actions = arrayOf(
                "写段评",
                "解释生词",
                if (bookmarked) "取消这里的书签" else "把这段加为书签"
            )
            AlertDialog.Builder(it.context)
                .setItems(actions) { _, which ->
                    when (which) {
                        0 -> onBubbleClick(position)
                        1 -> onExplainClick(paragraphs[position])
                        else -> onBookmarkClick(position)
                    }
                }
                .show()
            true
        }
    }

    override fun getItemCount(): Int = paragraphs.size

    private fun dp(holder: ViewHolder, value: Int): Int =
        (value * holder.itemView.resources.displayMetrics.density).toInt()

    private fun roundedBubble(holder: ViewHolder, color: Int): GradientDrawable {
        val density = holder.itemView.resources.displayMetrics.density
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 12f * density
            setColor(color)
        }
    }

    private fun withAlpha(color: Int, alpha: Float): Int {
        val a = (alpha * 255).toInt().coerceIn(0, 255)
        return (color and 0x00FFFFFF) or (a shl 24)
    }
}
