package com.tianyun.reader.reader

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.tianyun.reader.R
import com.tianyun.reader.data.Chapter
import com.tianyun.reader.data.Chapters

/**
 * 目录面板：章节列表 + 当前章高亮 + 打开自动滚到当前章。
 * 交互参考微信读书的目录（点一章直接跳过去）与 sakura-read（目录定位在当前章）。
 */
class ChapterSheet(
    context: Context,
    private val chapters: List<Chapter>,
    private val currentParagraph: Int,
    private val onPick: (Int) -> Unit
) : BottomSheetDialog(context) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val view = LayoutInflater.from(context).inflate(R.layout.sheet_chapters, null)
        setContentView(view)

        view.findViewById<TextView>(R.id.chapterCount).text = "共 ${chapters.size} 章"
        val list = view.findViewById<LinearLayout>(R.id.chapterList)
        val scroll = view.findViewById<ScrollView>(R.id.chapterScroll)

        val currentIndex = Chapters.indexOf(chapters, currentParagraph)
        var currentView: View? = null

        chapters.forEachIndexed { index, chapter ->
            val item = TextView(context).apply {
                text = chapter.title
                textSize = 14f
                setPadding(dp(20), dp(13), dp(20), dp(13))
                val active = index == currentIndex
                setTextColor(Color.parseColor(if (active) "#2E4A36" else "#4A3E2C"))
                if (active) {
                    typeface = Typeface.DEFAULT_BOLD
                    setBackgroundColor(Color.parseColor("#E7EFE6"))
                }
                setOnClickListener {
                    onPick(chapter.start)
                    dismiss()
                }
            }
            list.addView(item)
            if (index == currentIndex) currentView = item
        }

        currentView?.let { target ->
            scroll.post {
                scroll.smoothScrollTo(0, (target.top - dp(90)).coerceAtLeast(0))
            }
        }
    }

    private fun dp(value: Int): Int = (value * context.resources.displayMetrics.density).toInt()
}
