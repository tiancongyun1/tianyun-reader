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

    /** 从系统文件选择器导入一本书，返回保存后的文件 */
    fun import(context: Context, uri: Uri, displayName: String): File? {
        val safeName = sanitize(displayName)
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
            if (target.exists() && target.length() > 0) target else null
        } catch (e: Exception) {
            null
        }
    }

    private fun sanitize(name: String): String {
        val cleaned = name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
        return if (cleaned.isEmpty()) "unnamed.txt" else cleaned.take(120)
    }

    companion object {
        val SUPPORTED = setOf("txt", "epub", "cbz", "zip")
    }
}
