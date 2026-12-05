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
 * 174 个说话人带 AISHELL-3 官方属性标签（年龄/性别/口音），自动生成语义名，
 * 不用逐个盲听；主观角色感仍需试听确认。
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
                val mb = s.bytes / 1024 / 1024
                val speed = when {
                    s.speed >= 1024 * 1024 -> "%.1f MB/s".format(s.speed / 1024.0 / 1024)
                    s.speed >= 1024 -> "%.0f KB/s".format(s.speed / 1024.0)
                    else -> ""
                }
                statusText.text = "下载语音包… ${s.progress}% · $mb MB" +
                    (if (speed.isNotEmpty()) " · $speed" else "") +
                    (if (s.source.isNotEmpty()) " · ${s.source}" else "")
                handler.postDelayed(this, 200)
            } else if (s.error.isNotEmpty()) {
                statusText.text = "下载失败：${s.error}"
                refreshReady()
            } else if (s.done) {
                statusText.text = "174 种音色已就绪"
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
        container.addView(note("APK 已内置 AIShell3 语音包（约 30MB），开箱即用，174 个说话人无需下载。下面的按钮只在想重装/修复时用。每个声音已按 AISHELL-3 官方标注生成「青年女声·北方」这类标签，无需逐个盲听；标签只说明年龄/性别/口音，具体角色感请试听确认。"))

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

        val downloadBtn = Button(this).apply { text = "恢复/重装 174 音色包" }
        downloadBtn.setOnClickListener {
            executor.execute { VoicePackStore.download(this) }
            handler.post(poll)
        }
        container.addView(downloadBtn)

        val deleteBtn = Button(this).apply { text = "删除语音包（释放约 33MB）" }
        deleteBtn.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("删除语音包？")
                .setMessage("删除可释放约 33MB，角色映射也会清空；以后点「恢复/重装」可从 APK 本地还原，不耗流量。")
                .setPositiveButton("删除") { _, _ ->
                    VoicePackStore.delete(this)
                    refreshReady()
                    Toast.makeText(this, "已删除", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("取消", null).show()
        }
        container.addView(deleteBtn)

        container.addView(heading("角色映射"))
        container.addView(note("朗读时旁白用「旁白」音色，人物对白用「对白」音色；也可以按性别/年龄筛选，或加自定义角色。"))
        val autoBtn = Button(this).apply { text = "一键智能分配（旁白成年女声 / 对白青年男声）" }
        autoBtn.setOnClickListener {
            val speakers = VoicePackStore.speakers(this@VoiceLibraryActivity)
            if (speakers.isEmpty()) {
                Toast.makeText(this, "先点「恢复/重装」让音色包就绪", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val (main, dialogue) = SpeakerLabels.autoAssign(this, speakers)
            VoicePackStore.setMainSid(this, main)
            VoicePackStore.setDialogueSid(this, dialogue)
            refreshReady()
            Toast.makeText(this, "已按官方属性分配，点「试听」确认", Toast.LENGTH_SHORT).show()
        }
        container.addView(autoBtn)
        rolesBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        container.addView(rolesBox)

        setContentView(scroll)
        // 老用户升级后随包音色可能还没落地：先在后台释放，再刷状态
        executor.execute {
            NeuralTts.installBundledVoicePack(this)
            runOnUiThread { refreshReady() }
        }
        refreshReady()
        if (VoicePackStore.state.downloading) handler.post(poll)
    }

    private fun refreshReady() {
        val ready = NeuralTts.voicePackReady(this)
        statusText.text = if (ready) "已内置 174 种音色（无需下载）" else "音色包不可用 · 点下方按钮从 APK 恢复或重新下载"
        rolesBox.removeAllViews()
        if (!ready) {
            rolesBox.addView(note("点「恢复/重装」让音色包就绪后，就能试听和映射角色。"))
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
            text = if (sid in speakers.indices) {
                val info = SpeakerLabels.info(this@VoiceLibraryActivity, speakers[sid])
                "$name：${SpeakerLabels.display(this@VoiceLibraryActivity, speakers[sid])}" +
                    if (info != null) "\n建议：${info.roleHint}" else ""
            } else "$name：未设置"
            textSize = 14f; setTextColor(0xFF332C22.toInt())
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

    private fun showSpeakerPicker(
        role: String,
        current: Int,
        speakers: List<String>,
        custom: Boolean,
        indices: List<Int>? = null
    ) {
        val choices = indices ?: speakers.indices.toList()
        val labels = choices.map { SpeakerLabels.display(this, speakers[it]) }
        val builder = AlertDialog.Builder(this)
            .setTitle("为「$role」选择说话人（点一个试听+选用）")
            .setAdapter(ArrayAdapter(this, android.R.layout.simple_list_item_1, labels)) { _, which ->
                val sid = choices[which]
                if (custom) VoicePackStore.setRole(this, role, sid)
                else if (role == "旁白") VoicePackStore.setMainSid(this, sid)
                else VoicePackStore.setDialogueSid(this, sid)
                handler.post { refreshReady() }
                preview(sid)
            }
        if (indices == null) {
            builder.setNeutralButton("按标签筛选") { _, _ -> showSpeakerFilter(role, current, speakers, custom) }
        }
        builder.setNegativeButton("取消", null).show()
    }

    /** 先选性别、再选年龄段，避免 174 个裸编号里翻找 */
    private fun showSpeakerFilter(role: String, current: Int, speakers: List<String>, custom: Boolean) {
        val genders = arrayOf("女声", "男声", "不限")
        AlertDialog.Builder(this)
            .setTitle("第 1 步：性别")
            .setItems(genders) { _, g ->
                val gender = if (g == 0) "female" else if (g == 1) "male" else null
                val ages = arrayOf("少年（14岁以下）", "青年（14-25岁）", "成年（26-40岁）", "中老年（41岁以上）", "不限")
                AlertDialog.Builder(this)
                    .setTitle("第 2 步：年龄段")
                    .setItems(ages) { _, a ->
                        val age = when (a) { 0 -> "A"; 1 -> "B"; 2 -> "C"; 3 -> "D"; else -> null }
                        val found = SpeakerLabels.filter(this, speakers, gender, age)
                        if (found.isEmpty()) {
                            Toast.makeText(this, "没有符合该条件的音色，换一个组合", Toast.LENGTH_SHORT).show()
                        } else {
                            showSpeakerPicker(role, current, speakers, custom, found)
                        }
                    }
                    .setNegativeButton("取消", null).show()
            }
            .setNegativeButton("取消", null).show()
    }

    private fun showAddRole(speakers: List<String>) {
        val input = android.widget.EditText(this).apply {
            setText("角色 ${VoicePackStore.roleSids(this@VoiceLibraryActivity).size + 1}")
            textSize = 16f
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        AlertDialog.Builder(this)
            .setTitle("新角色名字")
            .setView(input)
            .setPositiveButton("创建") { _, _ ->
                val name = input.text.toString().trim().ifEmpty { "角色${VoicePackStore.roleSids(this@VoiceLibraryActivity).size + 1}" }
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
