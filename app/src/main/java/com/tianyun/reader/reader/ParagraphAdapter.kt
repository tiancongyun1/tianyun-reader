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
    private val onExplainClick: (String) -> Unit = {}
) : RecyclerView.Adapter<ParagraphAdapter.ViewHolder>() {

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

        val count = counts[position] ?: 0
        holder.bubble.text = if (count > 0) "评 $count" else "＋评"
        holder.bubble.setTextColor(if (count > 0) bubbleTextColor else withAlpha(bubbleTextColor, 0.55f))
        // 用代码画圆角气泡：直接 setBackgroundColor 会把圆角和描边一起抹掉，变成方块
        holder.bubble.background = roundedBubble(holder, bubbleBg)
        holder.bubble.setOnClickListener { onBubbleClick(position) }
        // 单击正文 = 唤出/收起顶栏与底部工具栏（微信读书、番茄小说都是这个交互）
        holder.text.setOnClickListener { onTextClick() }
        // 长按给两个明确入口：段评 或 解释这段文字里的生词（不偷偷替换原功能）
        holder.text.setOnLongClickListener {
            AlertDialog.Builder(it.context)
                .setItems(arrayOf("写段评", "解释生词")) { _, which ->
                    if (which == 0) onBubbleClick(position) else onExplainClick(paragraphs[position])
                }
                .show()
            true
        }
    }

    override fun getItemCount(): Int = paragraphs.size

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
