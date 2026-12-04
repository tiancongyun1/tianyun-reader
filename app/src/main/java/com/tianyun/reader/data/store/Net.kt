package com.tianyun.reader.data.store

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.Charset
import java.util.zip.GZIPInputStream

/**
 * 轻量 HTTP：原生 HttpURLConnection，零依赖；统一超时与 UA，避免长期挂起。
 *
 * 打开 gzip：古登堡列表 JSON 有 56KB，压缩后约 9KB，弱网下列表能快 2-3 倍。
 */
internal object Net {

    /** 列表/搜索 8 秒：再久的源基本也回不来，早失败早降级 */
    const val TIMEOUT_MS = 8_000

    fun get(url: String, headers: Map<String, String> = emptyMap()): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = TIMEOUT_MS
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", UA)
        conn.setRequestProperty("Accept-Encoding", "gzip")
        headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
        return try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            val charset = conn.contentType
                ?.let { Regex("charset=([^;\\s]+)", RegexOption.IGNORE_CASE).find(it)?.groupValues?.get(1) }
                ?.let { runCatching { Charset.forName(it) }.getOrNull() }
                ?: Charsets.UTF_8
            val raw = conn.inputStream.use { input ->
                val stream = if (conn.contentEncoding?.contains("gzip", true) == true) {
                    GZIPInputStream(input)
                } else input
                stream.readBytes()
            }
            raw.toString(charset)
        } finally {
            conn.disconnect()
        }
    }

    fun download(url: String, onProgress: ((Long, Long) -> Unit)? = null): ByteArray {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = TIMEOUT_MS
        conn.readTimeout = 30_000
        conn.instanceFollowRedirects = true
        conn.setRequestProperty("User-Agent", UA)
        return try {
            val code = conn.responseCode
            if (code !in 200..299) throw IOException("HTTP $code")
            val total = conn.contentLength.toLong()
            conn.inputStream.use { input ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                var read: Int
                var done = 0L
                while (input.read(buf).also { read = it } != -1) {
                    out.write(buf, 0, read)
                    done += read
                    if (total > 0) onProgress?.invoke(done, total)
                }
                out.toByteArray()
            }
        } finally {
            conn.disconnect()
        }
    }

    /** 相对地址转绝对地址 */
    fun abs(base: String, href: String): String = when {
        href.startsWith("http://") || href.startsWith("https://") -> href
        href.startsWith("//") -> "https:$href"
        href.startsWith("/") -> {
            val u = URL(base)
            "${u.protocol}://${u.authority}$href"
        }
        else -> {
            val u = URL(base)
            val path = u.path.substringBeforeLast('/', "")
            "${u.protocol}://${u.authority}$path/$href"
        }
    }

    private const val UA = "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 " +
        "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36 TianyunReader/0.6"
}
