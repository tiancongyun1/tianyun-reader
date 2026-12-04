package com.tianyun.reader.tts

import android.app.AlertDialog
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.Executors

/**
 * 音色库：下载 AIShell3（174 说话人）、试听、把说话人映射成角色（旁白/对白/自定义）。
 *
 * 参考樱读的语音包按需下载 + dsh-voice-mode 的音色步进切换 + 喜马拉雅固定试听句。
 * 174 个说话人是 SSBxxxx 编号，没有语义标签，所以让用户试听后自己命名角色。
 */
class VoiceLibraryActivity : AppCompatActivity() {

    private val handler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor { Thread(it, "voice-library").apply { isDaemon = true } }
    private val previewPipeline = SpeechPipeline()
    private val previewPlayer = SpeechPlayer()
    private val poll = object : Runnable {
        override fun run() {
            val s = VoicePackStore.state
            if (s.downloading) {
                progressBar.progress = s.progress
                statusText.text = "下载语音包… ${s.progress}%"
                handler.postDelayed(this, 200)
            } else if (s.error.isNotEmpty()) {
                statusText.text = "下载失败：${s.error}"
                refreshReady()
            } else if (s.done) {
                statusText.text = "已下载 174 种音色"
                refreshReady()
            }
        }
    }

    private lateinit var scroll: ScrollView
    private lateinit var container: LinearLayout
    private lateinit var statusText: TextView
    private lateinit var progressBar: ProgressBar
    private lateinit var rolesBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "音色库"
        scroll = ScrollView(this)
        container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(40))
        }
        scroll.addView(container, ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))

        container.addView(heading("音色库 · 174 种声音"))
        container.addView(note("APK 只带 2 个基础音色。下载 AIShell3 语音包（约 30MB）后，一个模型里就能切换 174 个不同说话人——试听后把它们命名成「旁白」「壮汉」「小孩」等角色。"))

        statusText = TextView(this).apply {
            textSize = 16f; setTextColor(0xFF2E4A36.toInt())
            setPadding(0, dp(16), 0, dp(8))
        }
        container.addView(statusText)

        progressBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        container.addView(progressBar)

        val downloadBtn = Button(this).apply { text = "下载 174 音色语音包" }
        downloadBtn.setOnClickListener {
            executor.execute { VoicePackStore.download(this) }
            handler.post(poll)
        }
        container.addView(downloadBtn)

        val deleteBtn = Button(this).apply { text = "删除语音包（释放约 33MB）" }
        deleteBtn.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("删除语音包？")
                .setMessage("删除后角色映射也会清空，基础音色不受影响。")
                .setPositiveButton("删除") { _, _ ->
                    VoicePackStore.delete(this)
                    refreshReady()
                    Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("取消", null).show()
        }
        container.addView(deleteBtn)

        container.addView(heading("角色映射"))
        container.addView(note("每个角色绑定一个说话人。朗读时旁白用「旁白」音色，人物对白用「对白」音色；也可以加自定义角色。"))
        rolesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(rolesBox)

        setContentView(scroll)
        refreshReady()
        if (VoicePackStore.state.downloading) handler.post(poll)
    }

    private fun refreshReady() {
        val ready = NeuralTts.voicePackReady(this)
        statusText.text = if (ready) "已下载 174 种音色" else "未下载 · 当前用内置音色"
        rolesBox.removeAllViews()
        if (!ready) {
            rolesBox.addView(note("下载语音包后才能试听和映射角色。"))
            return
        }
        val speakers = VoicePackStore.speakers(this)
        addRoleRow("旁白", VoicePackStore.mainSid(this), speakers)
        addRoleRow("对白", VoicePackStore.dialogueSid(this), speakers)
        VoicePackStore.roleSids(this).keys.sorted().forEach { name ->
            addRoleRow(name, VoicePackStore.roleSids(this)[name] ?: -1, speakers, custom = true)
        }
        val addBtn = Button(this).apply { text = "+ 添加自定义角色" }
        addBtn.setOnClickListener { showAddRole(speakers) }
        rolesBox.addView(addBtn)
    }

    private fun addRoleRow(name: String, sid: Int, speakers: List<String>, custom: Boolean = false) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(8))
        }
        val label = TextView(this).apply {
            text = "$name：${if (sid in speakers.indices) speakers[sid] else "未设置"}"
            textSize = 15f; setTextColor(0xFF332C22.toInt())
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        row.addView(label)

        val preview = Button(this).apply { text = "试听" }
        preview.setOnClickListener {
            if (sid !in speakers.indices) {
                Toast.makeText(this, "请先选择说话人", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            preview(sid)
        }
        row.addView(preview)

        val choose = Button(this).apply { text = "更换" }
        choose.setOnClickListener { showSpeakerPicker(name, sid, speakers, custom) }
        row.addView(choose)

        if (custom) {
            val del = Button(this).apply { text = "删除" }
            del.setOnClickListener {
                VoicePackStore.removeRole(this, name)
                refreshReady()
            }
            row.addView(del)
        }
        rolesBox.addView(row)
    }

    private fun showSpeakerPicker(role: String, current: Int, speakers: List<String>, custom: Boolean) {
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, speakers)
        AlertDialog.Builder(this)
            .setTitle("为「$role」选择说话人（点一个试听+选用）")
            .setAdapter(adapter) { _, which ->
                if (custom) VoicePackStore.setRole(this, role, which)
                else if (role == "旁白") VoicePackStore.setMainSid(this, which)
                else VoicePackStore.setDialogueSid(this, which)
                handler.post { refreshReady() }
                preview(which)
            }
            .setNegativeButton("取消", null)
            .show()
    }

    private fun showAddRole(speakers: List<String>) {
        val input = TextView(this).apply {
            text = "角色 ${VoicePackStore.roleSids(this).size + 1}"
            textSize = 16f
            setPadding(dp(20), dp(12), dp(20), dp(12))
            setBackgroundResource(android.R.drawable.editbox_background)
        }
        AlertDialog.Builder(this)
            .setTitle("新角色名字")
            .setView(input)
            .setPositiveButton("创建") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "角色${VoicePackStore.roleSids(this).size + 1}" }
                showSpeakerPicker(name, -1, speakers, custom = true)
            }
            .setNegativeButton("取消", null).show()
    }

    /** 固定试听句：同一句话才听得出音色差别 */
    private fun preview(sid: Int) {
        val voice = VoicePackStore.voiceFor(this, sid) ?: return
        val text = "保安推开大门，他抬头看了看天，低声说：今天天气不错。"
        executor.execute {
            val audio = previewPipeline.take(this, voice, text, 1.0f)
            if (audio != null && audio.samples.isNotEmpty()) {
                previewPlayer.play(audio.samples, audio.sampleRate)
            } else {
                handler.post { Toast.makeText(this, "试听失败：${NeuralTts.lastError}", Toast.LENGTH_SHORT).show() }
            }
        }
    }

    private fun heading(text: String) = TextView(this).apply {
        this.text = text
        textSize = 19f; setTextColor(0xFF2E4A36.toInt())
        setPadding(0, dp(18), 0, dp(6))
    }

    private fun note(text: String) = TextView(this).apply {
        this.text = text
        textSize = 13f; setTextColor(0xFF6B5C46.toInt())
        setPadding(0, dp(4), 0, dp(10))
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        super.onDestroy()
        handler.removeCallbacks(poll)
        previewPipeline.shutdown()
        previewPlayer.reset()
    }
}
