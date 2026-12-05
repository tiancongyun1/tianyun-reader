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
import com.tianyun.reader.llm.LlmAssistant
import com.tianyun.reader.llm.LlmEngine
import com.tianyun.reader.llm.LlmModelStore
import com.tianyun.reader.llm.SceneDirector
import com.tianyun.reader.tts.TtsController
import java.util.concurrent.Executors

/**
 * AI 面板：模型按需下载 + 场景导演（分配音色/背景音）+ 生词解释 + 本章摘要。
 *
 * 这个模型是**为读这本书服务的**，不是通用聊天：
 * - 场景导演：判断每一段是什么场景、对白是男是女 → 听书换背景音、换音色
 * - 生词解释：本地词库优先，未收录才问模型
 * - 本章摘要：只取本章前 3000 字，控制首字延迟
 *
 * 诚实原则：本地词库命中标「本地词库」；走模型标「AI 生成，仅供参考」；
 * 模型没下载或回答格式不对，就明说并保持原有规则，绝不假装分析成功。
 */
class AiSheet(
    context: Context,
    private val chapterText: String,
    private val presetWord: String = "",
    private val paragraphs: List<String> = emptyList(),
    private val startIndex: Int = 0
) : BottomSheetDialog(context) {

    companion object {
        // 全局单线程：面板关闭后下载仍可继续，状态由 LlmModelStore.state 持有，下次打开能看到
        private val executor = Executors.newSingleThreadExecutor { Thread(it, "ai-sheet").apply { isDaemon = true } }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var downloadBtn: Button
    private lateinit var lightBtn: Button
    private lateinit var standardBtn: Button
    private lateinit var sceneBtn: Button
    private lateinit var sceneText: TextView
    private lateinit var wordInput: EditText
    private lateinit var resultText: TextView

    private var selected: LlmModelStore.Spec = LlmModelStore.LIGHT

    private val poll = object : Runnable {
        override fun run() {
            val s = LlmModelStore.state
            if (s.downloading) {
                val spec = LlmModelStore.ALL.firstOrNull { it.id == s.specId } ?: selected
                progressBar.visibility = View.VISIBLE
                progressBar.progress = s.progress
                val mb = s.bytes / 1024 / 1024
                val totalMb = (if (s.total > 0) s.total else spec.bytes) / 1024 / 1024
                statusText.text = "下载 ${spec.label}\n${s.progress}% · $mb / $totalMb MB · ${speedText(s.speed)}" +
                    (if (s.source.isNotEmpty()) " · ${s.source}" else "")
                downloadBtn.text = "取消下载"
                handler.postDelayed(this, 300)
            } else {
                progressBar.visibility = View.GONE
                val ready = LlmModelStore.readySpec(context)
                when {
                    s.error.isNotEmpty() -> {
                        statusText.text = "下载失败：${s.error}"
                        downloadBtn.text = "重试下载"
                    }
                    ready != null -> {
                        statusText.text = "已就绪：${ready.label}\n${ready.hint}"
                        downloadBtn.text = "删除已下载模型"
                    }
                    else -> {
                        statusText.text = "还没有模型。选一档下载后即可用 AI 分场景、解释生词、写摘要。"
                        downloadBtn.text = "下载 ${selected.label}"
                    }
                }
            }
            renderSpecButtons()
        }
    }

    override fun onCreate(savedInstanceState: android.os.Bundle?) {
        super.onCreate(savedInstanceState)
        selected = LlmModelStore.current(context)

        val scroll = ScrollView(context)
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(28))
        }
        scroll.addView(box, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        box.addView(title("AI 阅读助手"))
        box.addView(note("这个模型只为读这本书服务：判断每段的场景、对白性别和角色名，给听书分配稳定音色与背景音；顺便解释生词、写本章摘要。全程离线，不上传任何内容。"))

        // ---------- 模型档位 ----------
        box.addView(title("模型"))
        lightBtn = Button(context).apply {
            text = "${LlmModelStore.LIGHT.label}\n${LlmModelStore.LIGHT.hint}"
            textSize = 13f
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { choose(LlmModelStore.LIGHT) }
        }
        box.addView(lightBtn)
        standardBtn = Button(context).apply {
            text = "${LlmModelStore.STANDARD.label}\n${LlmModelStore.STANDARD.hint}"
            textSize = 13f
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(8))
            setOnClickListener { choose(LlmModelStore.STANDARD) }
        }
        box.addView(standardBtn)

        statusText = TextView(context).apply {
            textSize = 13f; setTextColor(0xFF6B5C46.toInt())
            setPadding(0, dp(8), 0, dp(6))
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
            val s = LlmModelStore.state
            when {
                s.downloading -> {
                    LlmModelStore.cancel()
                    Toast.makeText(context, "已请求取消，已下载部分保留，下次可续传", Toast.LENGTH_SHORT).show()
                }
                LlmModelStore.readySpec(context) != null -> {
                    AlertDialog.Builder(context)
                        .setTitle("删除已下载的模型？")
                        .setMessage("删掉后 AI 分场景、生词解释、摘要都不能用；生词仍可查本地词库。")
                        .setPositiveButton("删除") { _, _ ->
                            LlmModelStore.deleteAll(context)
                            poll.run()
                        }
                        .setNegativeButton("取消", null).show()
                }
                else -> startDownload(selected)
            }
        }
        box.addView(downloadBtn)

        // ---------- AI 场景朗读 ----------
        box.addView(title("AI 场景朗读"))
        box.addView(note("分析当前位置往后 40 段：逐段判断打斗/集市/雨夜，以及对白是男是女。" +
            "结果直接交给听书——背景音按段切换，对白按性别换音色。8 段一批，一批约几秒。"))
        sceneBtn = Button(context).apply { text = "分析这一段（约 40 段）" }
        sceneBtn.setOnClickListener { runSceneAnalysis() }
        box.addView(sceneBtn)
        sceneText = TextView(context).apply {
            textSize = 13f
            setTextColor(0xFF332C22.toInt())
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        box.addView(sceneText)

        // ---------- 生词 ----------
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

        // ---------- 摘要 ----------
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

        box.addView(note("模型由你自己下载，App 不上传任何内容。"))

        setContentView(scroll)
        poll.run()
        renderSceneState()
    }

    private fun choose(spec: LlmModelStore.Spec) {
        selected = spec
        if (LlmModelStore.isReady(context, spec)) {
            LlmModelStore.setCurrent(context, spec)
            // 换档后旧引擎要卸载，下次问答才会用新模型重新加载
            LlmEngine.close()
            Toast.makeText(context, "已切换到 ${spec.label}", Toast.LENGTH_SHORT).show()
            poll.run()
            return
        }
        startDownload(spec)
    }

    private fun startDownload(spec: LlmModelStore.Spec) {
        if (LlmModelStore.state.downloading) {
            Toast.makeText(context, "正在下载，先等它完成或先取消", Toast.LENGTH_SHORT).show()
            return
        }
        selected = spec
        val warn = LlmModelStore.memoryWarning(context, spec)
        if (warn.isNotEmpty()) {
            AlertDialog.Builder(context)
                .setTitle("内存提示")
                .setMessage("$warn\n\n仍要下载吗？（下载不影响运行，加载模型时才吃内存）")
                .setPositiveButton("继续") { _, _ ->
                    executor.execute { LlmModelStore.download(context, spec) }
                    handler.post(poll)
                }
                .setNegativeButton("先不下载", null).show()
        } else {
            executor.execute { LlmModelStore.download(context, spec) }
            handler.post(poll)
        }
    }

    private fun runSceneAnalysis() {
        if (paragraphs.isEmpty()) {
            sceneText.text = "这本书还没加载完正文，稍后再试。"
            return
        }
        if (LlmModelStore.readySpec(context) == null) {
            sceneText.text = "还没下载模型。先在上面选一档下载（推荐轻量 327MB），再来做场景分析——" +
                "没有模型时听书仍按关键词判断场景。"
            return
        }
        sceneBtn.isEnabled = false
        sceneText.text = "正在分析…（模型逐批阅读正文）"
        SceneDirector.analyze(
            context = context,
            paragraphs = paragraphs,
            from = startIndex,
            count = 40,
            onProgress = { done, total ->
                handler.post { sceneText.text = "正在分析…第 ${done + 1}/${total.coerceAtLeast(1)} 批" }
            },
            onDone = { plan, message ->
                handler.post {
                    sceneBtn.isEnabled = true
                    if (plan == null) {
                        sceneText.text = "未应用：$message\n听书会继续用关键词规则判断场景。"
                    } else {
                        TtsController.applyScenePlan(plan)
                        sceneText.text = buildString {
                            append("已应用到听书（第 ${plan.from + 1}–${plan.to + 1} 段）：\n")
                            append("· 环境声 ${plan.sceneCount} 段（打斗 ${plan.scenes.count { it.value == "battle" }}、")
                            append("集市 ${plan.scenes.count { it.value == "market" }}、")
                            append("雨 ${plan.scenes.count { it.value == "rain" }}、")
                            append("风 ${plan.scenes.count { it.value == "wind" }}）\n")
                            append("· 认出 ${plan.roleCount} 个角色；男声 ${plan.maleCount} 段、女声 ${plan.femaleCount} 段\n")
                            append("· ${plan.batches} 批，耗时 ${plan.seconds} 秒\n")
                            append("同一角色全段固定一个音色（你在音色库手动命名的角色卡优先）。集市暂无可信音效保持静音；")
                            append("雨/风由代码合成，无需下载素材。")
                        }
                    }
                }
            }
        )
    }

    private fun renderSceneState() {
        val plan = TtsController.scenePlan()
        if (plan != null) {
            sceneText.text = "当前已应用：第 ${plan.from + 1}–${plan.to + 1} 段，环境声 ${plan.sceneCount} 段、" +
                "${plan.roleCount} 个角色、男声 ${plan.maleCount} 段、女声 ${plan.femaleCount} 段。"
            return
        }
        if (sceneText.text.isNullOrEmpty()) {
            sceneText.text = "尚未分析。不分析也能听，只是背景音靠关键词、对白只分「旁白/对白」两个音色。"
        }
    }

    private fun renderSpecButtons() {
        val ready = LlmModelStore.readySpec(context)
        lightBtn.text = "${LlmModelStore.LIGHT.label}\n${LlmModelStore.LIGHT.hint}" +
            if (ready?.id == LlmModelStore.LIGHT.id) "\n✓ 已下载" else ""
        standardBtn.text = "${LlmModelStore.STANDARD.label}\n${LlmModelStore.STANDARD.hint}" +
            if (ready?.id == LlmModelStore.STANDARD.id) "\n✓ 已下载" else ""
        lightBtn.alpha = if (selected.id == LlmModelStore.LIGHT.id) 1f else 0.7f
        standardBtn.alpha = if (selected.id == LlmModelStore.STANDARD.id) 1f else 0.7f
    }

    private fun speedText(bps: Long): String = when {
        bps >= 1024 * 1024 -> "%.1f MB/s".format(bps / 1024.0 / 1024)
        bps >= 1024 -> "%.0f KB/s".format(bps / 1024.0)
        else -> "$bps B/s"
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
