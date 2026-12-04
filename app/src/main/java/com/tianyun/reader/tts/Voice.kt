package com.tianyun.reader.tts

/**
 * 一个可朗读的声音。
 *
 * 两类来源：
 * 1. 内置音色（builtIn=true）：随包发布的 Piper 中文 VITS 模型，sid 恒为 0
 * 2. 语音包音色（builtIn=false）：用户按需下载的 AIShell3 多说话人模型，
 *    同一个 model.onnx 里含 174 个说话人，靠 sid 区分
 *
 * 用 data class 而不是 enum：174 个说话人是运行时从 speakers.txt 读出来的，
 * 编译期无法确定；内置音色仍提供静态常量，旧代码 `Voice.CHAOWEN` 照用。
 */
data class Voice(
    val key: String,
    val model: String,
    val label: String,
    val hint: String,
    val sid: Int = 0,
    val builtIn: Boolean = true
) {
    companion object {
        val CHAOWEN = Voice("chaowen", "chaowen", "超文 · 男声", "沉稳，适合正文")
        val XIAOYA = Voice("xiaoya", "xiaoya", "小雅 · 女声", "柔和，适合正文")
        val BUILT_IN = listOf(CHAOWEN, XIAOYA)

        /** AIShell3 说话人：key = "aishell3:<SSB编号>"，sid = 0..173 */
        fun aishell3(sid: Int, speakerId: String, label: String = speakerId) = Voice(
            key = "aishell3:$speakerId",
            model = "aishell3",
            label = label,
            hint = "AIShell3 音色 · $speakerId",
            sid = sid,
            builtIn = false
        )
    }
}
