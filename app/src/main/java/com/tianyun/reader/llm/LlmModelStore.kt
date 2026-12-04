package com.tianyun.reader.llm

import android.content.Context
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * 端侧 LLM 模型：按需下载 + 精确校验 + 可取消。
 *
 * 模型不进 APK（932MB），由用户在设置页主动下载到私有目录。
 * 大小与 SHA-256 来自 HuggingFace LiteRT 官方仓库的 LFS 元数据，
 * 下载后逐字节校验，防止半成品或被篡改的文件进入引擎。
 *
 * 参考樱读的语音包按需下载架构：显式入口 + 进度 + 可取消 + 失败给原因。
 */
object LlmModelStore {

    const val MODEL_NAME = "Qwen3-1.7B INT4（端侧阅读助手）"
    const val MODEL_URL =
        "https://huggingface.co/litert-community/Qwen3-1.7B/resolve/main/Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm"
    const val MODEL_SHA256 = "2a72330b504a6596d53a2c00923c57173b10f1b83e6a541213ffec08d1fc5de8"
    const val MODEL_BYTES = 977_184_032L

    data class DownloadState(
        val downloading: Boolean = false,
        val progress: Int = 0,
        val done: Boolean = false,
        val error: String = "",
        val bytes: Long = 0L
    )

    @Volatile
    var state = DownloadState()
        private set

    @Volatile
    private var cancelled = false

    fun cancel() {
        cancelled = true
    }

    fun modelFile(context: Context): File = File(context.filesDir, "llm/qwen3-1.7b-int4.litertlm")

    fun isReady(context: Context): Boolean {
        val f = modelFile(context)
        return f.exists() && f.length() == MODEL_BYTES
    }

    /** 阻塞调用，需放在后台线程。取消后抛 IllegalStateException("已取消")。 */
    fun download(context: Context) {
        if (state.downloading) return
        cancelled = false
        state = DownloadState(downloading = true, progress = 0)
        val tmp = File(context.cacheDir, "qwen3-download.litertlm")
        var conn: HttpURLConnection? = null
        try {
            conn = URL(MODEL_URL).openConnection() as HttpURLConnection
            conn.apply {
                connectTimeout = 20_000
                readTimeout = 120_000
                instanceFollowRedirects = true
                setRequestProperty("User-Agent", "TianyunReader/1.0")
            }
            conn.connect()
            if (conn.responseCode !in 200..299) {
                throw IllegalStateException("下载失败：HTTP ${conn.responseCode}")
            }
            val total = conn.contentLength.toLong().takeIf { it > 0 } ?: MODEL_BYTES
            BufferedInputStream(conn.inputStream, 64 * 1024).use { input ->
                FileOutputStream(tmp).use { out ->
                    val buf = ByteArray(64 * 1024)
                    var read: Int
                    var soFar = 0L
                    while (input.read(buf).also { read = it } != -1) {
                        if (cancelled) throw IllegalStateException("已取消")
                        out.write(buf, 0, read)
                        soFar += read
                        state = state.copy(
                            progress = (soFar * 99 / total).toInt().coerceIn(0, 99),
                            bytes = soFar
                        )
                    }
                    out.flush()
                }
            }
            if (cancelled) throw IllegalStateException("已取消")
            state = state.copy(progress = 99)

            if (tmp.length() != MODEL_BYTES) {
                throw IllegalStateException("下载不完整：${tmp.length()} / $MODEL_BYTES 字节")
            }
            val md = MessageDigest.getInstance("SHA-256")
            BufferedInputStream(tmp.inputStream()).use { input ->
                val buf = ByteArray(64 * 1024)
                var read: Int
                while (input.read(buf).also { read = it } != -1) md.update(buf, 0, read)
            }
            val actual = md.digest().joinToString("") { "%02x".format(it) }
            if (!actual.equals(MODEL_SHA256, ignoreCase = true)) {
                throw IllegalStateException("校验失败：文件可能损坏或被篡改")
            }

            val dest = modelFile(context)
            dest.parentFile?.mkdirs()
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            state = DownloadState(downloading = false, progress = 100, done = true, bytes = MODEL_BYTES)
        } catch (e: Throwable) {
            tmp.delete()
            state = DownloadState(downloading = false, error = e.message ?: "下载失败")
        } finally {
            conn?.disconnect()
        }
    }

    /** 删除模型，释放约 932MB；下载中先取消，避免删完又被写回 */
    fun delete(context: Context) {
        cancelled = true
        LlmEngine.close()
        modelFile(context).delete()
        state = DownloadState()
    }
}
