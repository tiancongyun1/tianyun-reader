package com.tianyun.reader.reader

import android.content.Context
import android.os.Bundle
import android.view.LayoutInflater
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.tianyun.reader.R
import com.tianyun.reader.data.CommentStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 段评弹窗：半屏，列出本段评论 + 输入框，全部本地存储 */
class CommentSheet(
    context: Context,
    private val bookId: String,
    private val paragraph: Int,
    private val store: CommentStore,
    private val onChanged: () -> Unit
) : BottomSheetDialog(context) {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val view = LayoutInflater.from(context).inflate(R.layout.sheet_comments, null)
        setContentView(view)

        val listBox = view.findViewById<LinearLayout>(R.id.commentList)
        val input = view.findViewById<EditText>(R.id.commentInput)
        val send = view.findViewById<TextView>(R.id.commentSend)
        // 强制深色文字，避免系统深色主题把输入文字变白导致看不清
        input.setTextColor(0xFF2B2620.toInt())

        fun refresh() {
            listBox.removeAllViews()
            val comments = store.list(bookId, paragraph)
            if (comments.isEmpty()) {
                listBox.addView(TextView(context).apply {
                    text = "还没有段评，来说第一句吧"
                    textSize = 14f
                    setTextColor(0xFF8A7C68.toInt())
                    setPadding(0, 32, 0, 32)
                })
            } else {
                for (c in comments) {
                    listBox.addView(TextView(context).apply {
                        text = "${c.text}\n  — ${formatTime(c.time)}"
                        textSize = 15f
                        setTextColor(0xFF332C22.toInt())
                        setPadding(0, 18, 0, 18)
                    })
                }
            }
        }

        refresh()
        send.setOnClickListener {
            val text = input.text.toString().trim()
            if (text.isEmpty()) {
                Toast.makeText(context, "写点什么再发送吧", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            store.add(bookId, paragraph, text)
            input.text.clear()
            refresh()
            onChanged()
        }
    }

    private fun formatTime(time: Long): String =
        SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(time))
}
