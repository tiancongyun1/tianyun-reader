package com.tianyun.reader.reader

import android.graphics.Typeface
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
    private val onBubbleClick: (Int) -> Unit
) : RecyclerView.Adapter<ParagraphAdapter.ViewHolder>() {

    private var textSize = 16f
    private var lineSpacing = 4
    private var textColor = 0xFF2B2620.toInt()
    private var bubbleBg = 0xFFF5EFE0.toInt()
    private var typeface: Typeface? = null

    fun updateCounts(newCounts: Map<Int, Int>) {
        counts = newCounts
        notifyDataSetChanged()
    }

    fun applyStyle(size: Float, spacing: Int, color: Int, bubbleBackground: Int, tf: Typeface?) {
        textSize = size
        lineSpacing = spacing
        textColor = color
        bubbleBg = bubbleBackground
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
        if (typeface != null) holder.text.typeface = typeface
        val count = counts[position] ?: 0
        holder.bubble.text = if (count > 0) "评 $count" else "＋评"
        holder.bubble.setBackgroundColor(bubbleBg)
        holder.bubble.setOnClickListener { onBubbleClick(position) }
        holder.text.setOnLongClickListener {
            onBubbleClick(position)
            true
        }
    }

    override fun getItemCount(): Int = paragraphs.size
}
