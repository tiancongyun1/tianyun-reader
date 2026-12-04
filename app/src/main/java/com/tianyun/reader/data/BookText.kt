package com.tianyun.reader.data

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * TXT 读取与分段。
 *
 * 关键点：Kotlin 的 File.readText(UTF_8) 遇到非法字节不会抛异常，而是把坏字节替换成
 * 替代字符（U+FFFD），所以"先试 UTF-8、失败再试 GBK"这种写法永远走不到 GBK 分支——
 * 结果就是 GBK 小说全变成乱码。这里改成用 REPORT 模式的严格解码器判断编码。
 */
object BookText {

    fun split(file: File): List<String> {
        val bytes = try {
            file.readBytes()
        } catch (e: Exception) {
            return listOf("无法读取此文件，请确认文件没有损坏。")
        }
        if (bytes.isEmpty()) return listOf("（这本书是空的）")

        val raw = decode(bytes) ?: return listOf("无法识别此文件的文字编码（支持 UTF-8 / GBK / GB18030 / UTF-16）。")
        val normalized = raw.replace("\r\n", "\n").replace('\r', '\n')

        val byBlank = normalized.split(Regex("\\n\\s*\\n"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val byLine = normalized.split('\n')
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        // 很多 TXT 小说是"一行一段、没有空行"，此时按空行切会切出极少数超长段落，
        // 既不好读也没法段落定位。这种情况下退回按行切分。
        val useLines = byLine.size > 10 && (
            byBlank.size < 5 ||
                byBlank.any { it.length > 3000 } && byLine.any { it.length < 300 }
            )
        val paragraphs = if (useLines) byLine else byBlank

        return paragraphs.ifEmpty { listOf("（这本书是空的）") }
    }

    /** 依次尝试 UTF-16(BOM) / UTF-8 / GB18030，严格校验，全部失败返回 null */
    private fun decode(bytes: ByteArray): String? {
        // UTF-16 带 BOM
        if (bytes.size >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xFE) return strict(bytes, 2, "UTF-16LE")
            if (b0 == 0xFE && b1 == 0xFF) return strict(bytes, 2, "UTF-16BE")
        }
        // UTF-8 BOM
        val start = if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()
        ) 3 else 0

        for (charset in listOf("UTF-8", "GB18030")) {
            strict(bytes, start, charset)?.let { return it }
        }
        // 兜底：宽松解码（保证有内容可读，总比报错强）
        return try {
            val data = if (start > 0) bytes.copyOfRange(start, bytes.size) else bytes
            String(data, Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    private fun strict(bytes: ByteArray, offset: Int, charsetName: String): String? = try {
        val decoder = Charset.forName(charsetName).newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        decoder.decode(ByteBuffer.wrap(bytes, offset, bytes.size - offset)).toString()
    } catch (e: Exception) {
        null
    }
}
