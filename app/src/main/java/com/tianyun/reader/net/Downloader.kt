package com.tianyun.reader.net

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.math.max

/**
 * 多源加速下载器：镜像轮换 + 断点续传 + 实时速度 + 严格校验。
 *
 * 为什么要自己写而不是继续用一轮 HttpURLConnection：
 * 1) 国内直连 huggingface.co / github releases 很慢甚至不通，必须按"镜像优先"轮换；
 * 2) 900MB 的模型一旦中途断网就从头再来，必须支持 Range 续传；
 * 3) 用户要看到"还剩多少 / 当前速度"，否则会以为卡死。
 *
 * 设计参考（见 docs/REFERENCE-CASES.md）：
 * - aria2：多源、断点续传、校验（吸收：镜像轮换 + Range + 校验后才落盘）
 * - Free Download Manager：失败自动换节点（吸收：换源保留已完成字节，仅校验失败才作废）
 * - huggingface_hub / hf_transfer：直连失败自动重试（吸收：同源重试一次再换源）
 * - 迅雷 / IDM（平台）：显示实时速度与剩余量（吸收：进度回调带 bps）
 *
 * 不做的事：不开多连接并发抢带宽（手机流量场景容易把小水管家打爆，收益也不稳定），
 * 不内置任何第三方加速站的写死地址——镜像列表集中在 Mirrors 里，便于以后替换。
 */
object Downloader {

    data class Source(val name: String, val url: String)

    data class Progress(
        val bytes: Long,
        val total: Long,
        val speed: Long,
        val source: String
    )

    sealed class Result {
        data class Ok(val file: File) : Result()
        data class Fail(val reason: String) : Result()
    }

    private class Cancelled : IOException("已取消")

    /** 校验失败：文件不可信，必须作废后换源，不能续传 */
    private class IntegrityError(message: String) : IOException(message)

    private const val CONNECT_TIMEOUT = 15_000
    private const val READ_TIMEOUT = 30_000
    private const val BUF = 128 * 1024

    /**
     * 依次尝试 sources，直到拿到一个通过大小与 SHA-256 校验的完整文件。
     * 阻塞调用，必须放在后台线程；isCancelled 返回 true 时尽快退出。
     */
    fun fetch(
        sources: List<Source>,
        dest: File,
        expectedBytes: Long = 0L,
        expectedSha256: String? = null,
        onProgress: (Progress) -> Unit = {},
        isCancelled: () -> Boolean = { false }
    ): Result {
        if (sources.isEmpty()) return Result.Fail("没有可用的下载源")
        dest.parentFile?.mkdirs()
        val partial = File(dest.absolutePath + ".part")
        val errors = StringBuilder()

        for (source in sources) {
            if (isCancelled()) return Result.Fail("已取消")
            var attempt = 0
            while (attempt < 2) {
                attempt++
                try {
                    transfer(source, partial, onProgress, isCancelled)
                    if (expectedBytes > 0 && partial.length() != expectedBytes) {
                        throw IntegrityError("文件大小不符：${partial.length()} / $expectedBytes 字节")
                    }
                    if (expectedSha256 != null) {
                        val actual = sha256(partial)
                        if (!actual.equals(expectedSha256, ignoreCase = true)) {
                            throw IntegrityError("校验失败：文件损坏或被篡改")
                        }
                    }
                    if (dest.exists()) dest.delete()
                    if (!partial.renameTo(dest)) {
                        partial.copyTo(dest, overwrite = true)
                        partial.delete()
                    }
                    return Result.Ok(dest)
                } catch (e: Cancelled) {
                    return Result.Fail("已取消")
                } catch (e: Throwable) {
                    if (isCancelled()) return Result.Fail("已取消")
                    val msg = e.message?.take(90) ?: e.javaClass.simpleName
                    if (e is IntegrityError) {
                        partial.delete()
                        errors.append("· ${source.name}：$msg\n")
                        break
                    }
                    errors.append("· ${source.name}（第 $attempt 次）：$msg\n")
                    // 网络类错误保留已下载部分，同源重试一次（走 Range 续传）
                    if (attempt >= 2) break
                    if (partial.length() == 0L) break
                }
            }
        }
        partial.delete()
        return Result.Fail(errors.toString().trim().ifEmpty { "所有下载源都失败了" })
    }

    private fun transfer(
        source: Source,
        partial: File,
        onProgress: (Progress) -> Unit,
        isCancelled: () -> Boolean
    ) {
        var start = if (partial.exists()) partial.length() else 0L
        val conn = (URL(source.url).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT
            readTimeout = READ_TIMEOUT
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", UA)
            setRequestProperty("Accept-Encoding", "identity")
            if (start > 0) setRequestProperty("Range", "bytes=$start-")
        }
        try {
            val code = conn.responseCode
            if (code == 416) {
                // 服务端认为范围非法：本地残留已不可信，重下
                partial.delete()
                throw IOException("续传范围无效，重新下载")
            }
            if (code !in 200..299) throw IOException("HTTP $code")
            if (code == 200 && start > 0) start = 0L   // 服务端不支持 Range，从头来

            val contentLength = conn.contentLength.toLong()
            val total = if (contentLength > 0) start + contentLength else 0L
            val raf = RandomAccessFile(partial, "rw")
            try {
                raf.seek(start)
                raf.setLength(start)
                var done = start
                var windowBytes = 0L
                var windowAt = System.currentTimeMillis()
                var speed = 0L
                conn.inputStream.use { input ->
                    val buf = ByteArray(BUF)
                    while (true) {
                        if (isCancelled()) throw Cancelled()
                        val read = input.read(buf)
                        if (read == -1) break
                        raf.write(buf, 0, read)
                        done += read
                        windowBytes += read
                        val now = System.currentTimeMillis()
                        if (now - windowAt >= 400) {
                            speed = windowBytes * 1000 / max(1L, now - windowAt)
                            windowBytes = 0
                            windowAt = now
                            onProgress(Progress(done, total, speed, source.name))
                        }
                    }
                }
                if (isCancelled()) throw Cancelled()
                onProgress(Progress(done, total, speed, source.name))
            } finally {
                raf.close()
            }
        } finally {
            conn.disconnect()
        }
    }

    fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered(BUF).use { input ->
            val buf = ByteArray(BUF)
            while (true) {
                val read = input.read(buf)
                if (read == -1) break
                md.update(buf, 0, read)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    private const val UA = "Mozilla/5.0 (Linux; Android 13) TianyunReader/0.6"
}
