package com.tianyun.reader.tts

/** 一句话：文本 + 是否人物对白（对白换另一个音色，听感上就是"分角色"） */
data class SpeechSegment(val text: String, val dialogue: Boolean)

/**
 * 把段落切成适合合成与播放的短句。
 *
 * 一次合成整段会有两个问题：长段落首音延迟高；断句全靠模型，遇到省略号、
 * 破折号会吞字。所以先按标点切句，再由播放器逐句合成、句间留自然停顿。
 */
object SpeechText {

    private const val MAX_LEN = 60
    private const val OPEN_QUOTES = "「『“‘"
    private const val CLOSE_QUOTES = "」』”’"
    private const val ENDS = "。！？…；!?;\n"

    fun segments(paragraph: String): List<SpeechSegment> {
        val text = paragraph.replace(Regex("[ \\t\\u3000]+"), " ").trim()
        if (text.isEmpty()) return emptyList()

        val out = ArrayList<SpeechSegment>()
        var buffer = StringBuilder()
        var inQuote = false
        var asciiQuote = false
        var sentenceDialogue = false

        fun flush() {
            val s = buffer.toString().trim()
            if (s.any { it.isLetterOrDigit() || it.code > 0x2E80 }) {
                if (s.length <= MAX_LEN) {
                    out.add(SpeechSegment(s, sentenceDialogue || inQuote))
                } else {
                    chunk(s).forEach { out.add(SpeechSegment(it, sentenceDialogue || inQuote)) }
                }
            }
            buffer = StringBuilder()
        }

        for (ch in text) {
            when {
                ch in OPEN_QUOTES -> { inQuote = true; sentenceDialogue = true }
                ch in CLOSE_QUOTES -> { buffer.append(ch); flush(); inQuote = false; sentenceDialogue = false; continue }
                ch == '"' -> { asciiQuote = !asciiQuote; if (asciiQuote) sentenceDialogue = true }
                else -> {}
            }
            buffer.append(ch)
            val isEnd = ch in ENDS
            val tooLong = buffer.length >= MAX_LEN
            if (isEnd || tooLong) {
                flush()
                // 对白结束后回到叙述音色
                if (!inQuote) sentenceDialogue = false
            }
        }
        flush()
        return out
    }

    /** 超长句按逗号/顿号再切，实在没标点就硬切 */
    private fun chunk(text: String): List<String> {
        val pieces = ArrayList<String>()
        var rest = text
        while (rest.length > MAX_LEN) {
            val window = rest.substring(0, MAX_LEN)
            val cut = window.lastIndexOfAny(charArrayOf('，', '、', '：', ',', ' '))
            val at = if (cut >= 12) cut + 1 else MAX_LEN
            pieces.add(rest.substring(0, at).trim())
            rest = rest.substring(at)
        }
        if (rest.isNotBlank()) pieces.add(rest.trim())
        return pieces
    }
}
