package com.tianyun.reader.data

import android.content.Context
import android.net.Uri
import java.io.File

/** 书库：只管理 App 私有目录 files/books 下的文件 */
class BookRepository(context: Context) {

    private val booksDir = File(context.filesDir, "books").apply { mkdirs() }

    fun listBooks(): List<File> =
        (booksDir.listFiles { f -> f.isFile && f.extension.lowercase() in SUPPORTED }
            ?: emptyArray()).sortedBy { it.name }

    /** 书库占用字节数（存储上限检查用） */
    fun totalBytes(): Long =
        (booksDir.listFiles() ?: emptyArray()).filter { it.isFile }.sumOf { it.length() }

    fun isComic(file: File): Boolean = file.extension.lowercase() in COMIC_EXT

    /** 删除一本书（含残留文件），失败返回 false */
    fun delete(file: File): Boolean = try {
        if (file.parentFile?.canonicalPath == booksDir.canonicalPath) file.delete() else false
    } catch (e: Exception) {
        false
    }

    /** 从系统文件选择器导入一本书，返回保存后的文件 */
    fun import(context: Context, uri: Uri, displayName: String): File? {
        val safeName = sanitize(displayName)
        // 不支持的后缀直接拒绝：否则文件会存进去但书架上永远看不到，用户以为"导入成功"了
        if (safeName.substringAfterLast('.', "").lowercase() !in SUPPORTED) return null
        var target = File(booksDir, safeName)
        var index = 1
        val dot = safeName.lastIndexOf('.')
        val base = if (dot > 0) safeName.substring(0, dot) else safeName
        val ext = if (dot > 0) safeName.substring(dot) else ""
        while (target.exists()) {
            target = File(booksDir, "$base($index)$ext")
            index++
        }
        return try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                target.outputStream().use { output -> input.copyTo(output) }
            }
            if (target.exists() && target.length() > 0) target else {
                target.delete()
                null
            }
        } catch (e: Exception) {
            target.delete()
            null
        }
    }

    /** 名字太长时保留扩展名，否则会被截断成无后缀文件而进不了书架 */
    private fun sanitize(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        if (cleaned.isEmpty()) return "unnamed.txt"
        if (cleaned.length <= 120) return cleaned
        val dot = cleaned.lastIndexOf('.')
        if (dot <= 0) return cleaned.take(120)
        val ext = cleaned.substring(dot).take(12)
        return cleaned.substring(0, minOf(dot, 108)) + ext
    }

    companion object {
        /** txt/epub 是小说；cbz/zip/pdf 归漫画阅读器 */
        val SUPPORTED = setOf("txt", "epub", "cbz", "zip", "pdf")
        val COMIC_EXT = setOf("cbz", "zip", "pdf")

        /** 用户约定的书库上限 20GB */
        const val MAX_STORAGE = 20L * 1024 * 1024 * 1024
    }
}
