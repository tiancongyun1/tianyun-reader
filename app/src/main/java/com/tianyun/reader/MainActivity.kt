package com.tianyun.reader

import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity

/**
 * 阶段 0 首页：仿真书本风格书架（静态示例书脊）。
 * 这里只验证「能安装、能打开、能看到仿真书架首页」。
 * 阶段 1 会把这里的示例数据替换成真实书库 + TXT/EPUB 导入。
 */
class MainActivity : AppCompatActivity() {

    data class DemoBook(val title: String, val color: Int)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        val shelf = findViewById<LinearLayout>(R.id.shelfRow)
        val demos = listOf(
            DemoBook("三体", Color.parseColor("#3E6B5B")),
            DemoBook("百年孤独", Color.parseColor("#8C4A3F")),
            DemoBook("小王子", Color.parseColor("#3E5C8C")),
            DemoBook("围城", Color.parseColor("#7A6A3A")),
            DemoBook("论语", Color.parseColor("#5A4A6E")),
            DemoBook("边城", Color.parseColor("#466B70"))
        )
        demos.forEach { book -> shelf.addView(buildSpine(book)) }
    }

    /** 造一个立体书脊：彩色书壳 + 阴影 + 书名 */
    private fun buildSpine(book: DemoBook): View {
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
            setColorFilter(book.color)
            scaleType = ImageView.ScaleType.FIT_XY
        }

        val label = TextView(ctx).apply {
            text = book.title
            textSize = 13f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(width - dp(6), dp(34))
        }

        wrapper.addView(cover)
        wrapper.addView(label)
        wrapper.setOnClickListener {
            Toast.makeText(ctx, "《${book.title}》将在阶段 1 开放阅读", Toast.LENGTH_SHORT).show()
        }
        return wrapper
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
