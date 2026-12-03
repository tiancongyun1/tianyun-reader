package com.tianyun.reader.reader

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.tianyun.reader.R
import com.tianyun.reader.data.CommentStore

/** 每个段落一个卡片：正文 + 右下角段评气泡 */
class ParagraphAdapter(
    private val paragraphs: List<String>,
    private var counts: Map<Int, Int>,
    private val onBubbleClick: (Int) -> Unit
) : RecyclerView.Adapter<ParagraphAdapter.ViewHolder>() {

    fun updateCounts(newCounts: Map<Int, Int>) {
        counts = newCounts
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
        val count = counts[position] ?: 0
        holder.bubble.text = if (count > 0) "评 $count" else "＋评"
        holder.bubble.setOnClickListener { onBubbleClick(position) }
        holder.text.setOnLongClickListener {
            onBubbleClick(position)
            true
        }
    }

    override fun getItemCount(): Int = paragraphs.size
}
