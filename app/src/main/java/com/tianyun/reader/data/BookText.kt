package com.tianyun.reader.data

import java.io.File
import java.nio.charset.Charset

/** 阶段 1 先把 TXT 按空行切成段落；EPUB 在阶段 2 接入 */
object BookText {

    fun split(file: File): List<String> {
        val raw = try {
            file.readText(Charsets.UTF_8)
        } catch (e: Exception) {
            try {
                file.readText(Charset.forName("GBK"))
            } catch (e2: Exception) {
                return listOf("无法读取此文件，请确认是有效的 UTF-8 / GBK 文本。")
            }
        }
        return raw.replace("\r\n", "\n").replace('\r', '\n')
            .split(Regex("\\n\\s*\\n"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .ifEmpty { listOf("（这本书是空的）") }
    }
}
