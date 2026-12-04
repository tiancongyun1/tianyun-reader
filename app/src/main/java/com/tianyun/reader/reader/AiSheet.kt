package com.tianyun.reader.reader

import android.app.AlertDialog
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.tianyun.reader.R
import com.tianyun.reader.llm.LlmAssistant
import com.tianyun.reader.llm.LlmEngine
import com.tianyun.reader.llm.LlmModelStore
import java.util.concurrent.Executors

/**
 * AI 阅读助手面板：模型按需下载 + 生词解释 + 本章摘要。
 *
 * 诚实原则：本地词库命中就标「本地词库」；走模型就标「AI 生成，仅供参考」。
 * 模型下载 932MB，显式按钮 + 进度 + 可取消，绝不后台偷跑。
 */
class AiSheet(
    context: Context,
    private val chapterText: String,
    private val presetWord: String = ""
) : BottomSheetDialog(context) {

    companion object {
        // 全局单线程：面板关闭后下载仍可继续，状态由 LlmModelStore.state 持有，下次打开能看到
        private val executor = Executors.newSingleThreadExecutor { Thread(it, "ai-sheet").apply { isDaemon = true } }
    }

    private val handler = Handler(Looper.getMainLooper())
    private val poll = object : Runnable {
        override fun run() {
            val s = LlmModelStore.state
            if (s.downloading) {
                progressBar.visibility = View.VISIBLE
                progressBar.progress = s.progress
                statusText.text = "下载模型… ${s.progress}%（${s.bytes / 1024 / 1024} / 932 MB）"
                downloadBtn.text = "取消下载"
                handler.postDelayed(this, 300)
            } else {
                progressBar.visibility = View.GONE
                if (s.error.isNotEmpty()) {
                    statusText.text = "下载失败：${s.error}"
                    downloadBtn.text = "重试下载"
                } else if (s.done || LlmModelStore.isReady(context)) {
                    statusText.text = "模型已就绪 · Qwen3-1.7B INT4（932MB）"
                    downloadBtn.text = "删除模型"
                } else {
                    statusText.text = "模型未下载 · 生词可用本地词库，摘要与生僻词需下载模型"
                    downloadBtn.text = "下载模型（932MB）"
                }
            }
        }
    }

    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var downloadBtn: Button
    private lateinit var wordInput: EditText
    private lateinit var resultText: TextView

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        val scroll = ScrollView(context)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(28))
        }
        scroll.addView(box, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        box.addView(title("AI 阅读助手"))
        statusText = TextView(context).apply {
            textSize = 13f; setTextColor(0xFF6B5C46.toInt())
            setPadding(0, dp(6), 0, dp(8))
        }
        box.addView(statusText)
        progressBar = ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        box.addView(progressBar)
        downloadBtn = Button(context)
        downloadBtn.setOnClickListener {
            if (LlmModelStore.state.downloading) {
                LlmModelStore.cancel()
                Toast.makeText(context, "已请求取消", Toast.LENGTH_SHORT).show()
            } else if (LlmModelStore.isReady(context)) {
                AlertDialog.Builder(context)
                    .setTitle("删除端侧模型？")
                    .setMessage("将释放约 932MB。生词本地词库仍可用；下载需重新连 WiFi。")
                    .setPositiveButton("删除") { _, _ ->
                        LlmModelStore.delete(context)
                        poll.run()
                    }
                    .setNegativeButton("取消", null).show()
            } else {
                val warn = LlmEngine.memoryWarning(context)
                if (warn.isNotEmpty()) {
                    AlertDialog.Builder(context)
                        .setTitle("内存提示")
                        .setMessage("$warn\n\n仍要下载吗？")
                        .setPositiveButton("继续") { _, _ -> startDownload() }
                        .setNegativeButton("先不下载", null).show()
                } else {
                    startDownload()
                }
            }
        }
        box.addView(downloadBtn)

        box.addView(title("生词解释"))
        box.addView(note("优先查本地词库（秒出、无幻觉）；未收录时走端侧模型，结果仅供参考。"))
        wordInput = EditText(context).apply {
            setText(presetWord)
            hint = "输入要解释的词"
            textSize = 16f
            setPadding(dp(16), dp(12), dp(16), dp(12))
            setBackgroundResource(android.R.drawable.editbox_background)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        box.addView(wordInput)
        val explainBtn = Button(context).apply { text = "解释这个词" }
        explainBtn.setOnClickListener {
            val word = wordInput.text.toString().trim()
            if (word.isEmpty()) {
                Toast.makeText(context, "先输入词语", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            resultText.text = "查询中…"
            LlmAssistant.explainAsync(context, word) { result ->
                handler.post {
                    val tag = if (result.error) "【失败】" else if (result.fromAi) "【AI 生成，仅供参考】" else "【本地词库】"
                    resultText.text = "$tag\n${result.text}"
                }
            }
        }
        box.addView(explainBtn)

        box.addView(title("本章摘要"))
        box.addView(note("只取本章前 3000 字生成，端侧推理约需十几秒到一分钟，请耐心等。"))
        val summaryBtn = Button(context).apply { text = "生成本章摘要" }
        summaryBtn.setOnClickListener {
            resultText.text = "正在生成摘要…（端侧推理，请稍候）"
            LlmAssistant.summarizeAsync(context, chapterText) { result ->
                handler.post {
                    resultText.text = if (result.text != null) {
                        "【AI 生成，仅供参考】\n${result.text}"
                    } else {
                        "摘要失败：${result.error}"
                    }
                }
            }
        }
        box.addView(summaryBtn)

        resultText = TextView(context).apply {
            textSize = 14f
            setTextColor(0xFF332C22.toInt())
            setPadding(dp(12), dp(14), dp(12), dp(14))
            setBackgroundResource(android.R.drawable.editbox_background)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        box.addView(resultText)

        box.addView(note("全程离线：你看的词、生成的摘要都不出手机。模型由你自己下载，App 不上传任何内容。"))

        setContentView(scroll)
        poll.run()
    }

    private fun startDownload() {
        executor.execute { LlmModelStore.download(context) }
        handler.post(poll)
    }

    private fun title(text: String) = TextView(context).apply {
        this.text = text
        textSize = 17f; setTextColor(0xFF2E4A36.toInt())
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, dp(14), 0, dp(6))
    }

    private fun note(text: String) = TextView(context).apply {
        this.text = text
        textSize = 12f; setTextColor(0xFF6B5C46.toInt())
        setPadding(0, dp(2), 0, dp(8))
    }

    private fun dp(v: Int) = (v * context.resources.displayMetrics.density).toInt()

    override fun dismiss() {
        super.dismiss()
        // 不 shutdown 全局 executor：下载是用户显式发起的，关面板不等于取消
        handler.removeCallbacks(poll)
    }
}
