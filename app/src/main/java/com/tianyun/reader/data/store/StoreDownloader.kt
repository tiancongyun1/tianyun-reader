package com.tianyun.reader.data.store

import android.content.Context
import java.io.File

/**
 * 书城下载器：下载 → 本地魔数/大小校验 → 按书架命名规则落盘。
 * 不审查内容（P6：源由用户自填、用户自负），但拦截伪装文件与坏数据。
 */
class StoreDownloader(private val context: Context) {

    sealed class Result {
        data class Ok(val file: File) : Result()
        data class Fail(val reason: String) : Result()
    }

    fun download(book: StoreBook, aggregator: SearchAggregator): Result {
        val bytes = try {
            aggregator.download(book)
        } catch (e: Exception) {
            return Result.Fail("下载失败：${e.message?.take(80) ?: "网络错误"}")
        }
        if (bytes.isEmpty()) return Result.Fail("下载内容为空")
        if (bytes.size > MAX_FILE) return Result.Fail("文件超过 ${MAX_FILE / 1024 / 1024}MB，请换一本书")

        val ext = when {
            looksLikeZip(bytes) && book.format.equals("epub", true) -> "epub"
            looksLikeZip(bytes) -> "cbz"
            looksLikePdf(bytes) -> "pdf"
            looksLikeText(bytes) -> "txt"
            else -> return Result.Fail("文件格式无法识别，已拦截（不是有效的书）")
        }

        val dir = File(context.filesDir, "books").apply { mkdirs() }
        val base = sanitize("${book.title} - ${book.author}")
        var target = File(dir, "$base.$ext")
        var i = 1
        while (target.exists()) {
            target = File(dir, "$base($i).$ext")
            i++
        }
        return try {
            target.writeBytes(bytes)
            if (target.length() != bytes.size.toLong()) {
                target.delete()
                Result.Fail("写入不完整，已清理")
            } else {
                Result.Ok(target)
            }
        } catch (e: Exception) {
            target.delete()
            Result.Fail("保存失败：${e.message?.take(80)}")
        }
    }

    private fun looksLikeZip(b: ByteArray) = b.size >= 4 && b[0] == 0x50.toByte() && b[1] == 0x4B.toByte()

    private fun looksLikePdf(b: ByteArray) = b.size >= 5 &&
        b[0] == 0x25.toByte() && b[1] == 0x50.toByte() && b[2] == 0x44.toByte() && b[3] == 0x46.toByte()

    private fun looksLikeText(b: ByteArray): Boolean {
        val sample = b.copyOf(minOf(b.size, 4096))
        val text = String(sample, Charsets.UTF_8)
        val bad = text.count { it == '\u0000' || it == '\u0001' }
        return bad < sample.size / 100
    }

    private fun sanitize(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|\\r\\n]"), "_").trim()
            .replace(Regex("\\s+"), " ")
        return (if (cleaned.length <= 80) cleaned else cleaned.take(80)).ifBlank { "下载的书" }
    }

    companion object {
        private const val MAX_FILE = 200L * 1024 * 1024
    }
}
