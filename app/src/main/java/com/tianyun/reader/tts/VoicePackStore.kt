package com.tianyun.reader.tts

import android.content.Context
import android.content.SharedPreferences
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * AIShell3 多说话人语音包：按需下载 + 校验 + 解压 + 角色映射。
 *
 * 参考樱读（sakura-read）的语音包按需下载架构：APK 只带基础音色，
 * 174 人音色包（30MB 压缩包 / 29MB 模型）由用户主动下载，控制 APK 体积。
 *
 * 安全：SHA-256 校验后才解压；解压路径做目录穿越检查；不落地任何可执行文件。
 */
object VoicePackStore {

    private const val PREFS = "voice_pack"
    private const val KEY_SPEAKERS = "speakers"          // "SSB0005,SSB0009,..."
    private const val KEY_ROLE_PREFIX = "role_"          // role_旁白 -> sid, role_对白 -> sid
    private const val KEY_MAIN_SID = "main_sid"
    private const val KEY_DIALOGUE_SID = "dialogue_sid"

    const val PACK_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/tts-models/vits-icefall-zh-aishell3.tar.bz2"
    const val PACK_SHA256 = "ab468db3a3308cdd861495e0db2f25d79418a0c00639f74944c7cdf5dd8c6ec1"
    const val PACK_BYTES = 31_559_701L

    data class DownloadState(
        val downloading: Boolean = false,
        val progress: Int = 0,
        val done: Boolean = false,
        val error: String = ""
    )

    @Volatile
    var state = DownloadState()
        private set

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun packDir(context: Context): File = File(NeuralTts.rootDir(context), "aishell3")

    /** 从 speakers.txt 读取说话人列表（下载后缓存到 prefs，避免每页 IO） */
    fun speakers(context: Context): List<String> {
        val cached = prefs(context).getString(KEY_SPEAKERS, null)
        if (!cached.isNullOrEmpty()) return cached.split(",")
        val file = File(packDir(context), "speakers.txt")
        if (!file.exists()) return emptyList()
        val list = file.readLines().map { it.trim() }.filter { it.isNotEmpty() }
        prefs(context).edit().putString(KEY_SPEAKERS, list.joinToString(",")).apply()
        return list
    }

    fun voiceFor(context: Context, sid: Int): Voice? {
        val list = speakers(context)
        if (sid !in list.indices) return null
        return Voice.aishell3(sid, list[sid])
    }

    /** 当前旁白/对白用的 AIShell3 sid（-1 = 未设置，用内置音色） */
    fun mainSid(context: Context): Int = prefs(context).getInt(KEY_MAIN_SID, -1)
    fun dialogueSid(context: Context): Int = prefs(context).getInt(KEY_DIALOGUE_SID, -1)

    fun setMainSid(context: Context, sid: Int) {
        prefs(context).edit().putInt(KEY_MAIN_SID, sid).apply()
    }

    fun setDialogueSid(context: Context, sid: Int) {
        prefs(context).edit().putInt(KEY_DIALOGUE_SID, sid).apply()
    }

    /** 角色卡：把自定义角色名映射到某个 sid（如「壮汉」-> 12） */
    fun roleSids(context: Context): Map<String, Int> =
        prefs(context).all.filterKeys { it.startsWith(KEY_ROLE_PREFIX) }
            .mapKeys { it.key.removePrefix(KEY_ROLE_PREFIX) }
            .mapValues { it.value as? Int ?: -1 }
            .filterValues { it >= 0 }

    fun setRole(context: Context, name: String, sid: Int) {
        prefs(context).edit().putInt(KEY_ROLE_PREFIX + name, sid).apply()
    }

    fun removeRole(context: Context, name: String) {
        prefs(context).edit().remove(KEY_ROLE_PREFIX + name).apply()
    }

    /**
     * 下载 + 校验 + 解压。阻塞调用，需在后台线程执行。
     * 失败时 state.error 有明确原因，不静默。
     */
    fun download(context: Context) {
        if (state.downloading) return
        state = DownloadState(downloading = true, progress = 0)
        val tmp = File(context.cacheDir, "aishell3.tar.bz2")
        try {
            downloadFile(tmp)
            state = state.copy(progress = 92)
            if (tmp.length() != PACK_BYTES) {
                throw IllegalStateException("下载不完整：${tmp.length()} / $PACK_BYTES 字节")
            }
            val actual = sha256(tmp)
            if (!actual.equals(PACK_SHA256, ignoreCase = true)) {
                throw IllegalStateException("校验失败：文件可能损坏或被篡改")
            }
            state = state.copy(progress = 95)
            extract(tmp, packDir(context))
            val count = File(packDir(context), "speakers.txt").readLines().size
            if (count < 100) throw IllegalStateException("音色包内容异常：只有 $count 个说话人")
            prefs(context).edit().putString(
                KEY_SPEAKERS,
                File(packDir(context), "speakers.txt").readLines()
                    .map { it.trim() }.filter { it.isNotEmpty() }.joinToString(",")
            ).apply()
            NeuralTts.invalidate("aishell3")
            state = DownloadState(downloading = false, progress = 100, done = true)
        } catch (e: Throwable) {
            tmp.delete()
            state = DownloadState(downloading = false, error = e.message ?: "下载失败")
        }
    }

    private fun downloadFile(dst: File) {
        val conn = URL(PACK_URL).openConnection() as HttpURLConnection
        conn.apply {
            connectTimeout = 20_000
            readTimeout = 60_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "TianyunReader/1.0")
        }
        conn.connect()
        if (conn.responseCode !in 200..299) {
            throw IllegalStateException("下载失败：HTTP ${conn.responseCode}")
        }
        val total = conn.contentLength.toLong()
        conn.inputStream.use { input ->
            FileOutputStream(dst).use { out ->
                val buf = ByteArray(32 * 1024)
                var read: Int
                var soFar = 0L
                while (input.read(buf).also { read = it } != -1) {
                    out.write(buf, 0, read)
                    soFar += read
                    if (total > 0) {
                        state = state.copy(progress = (soFar * 90 / total).toInt())
                    }
                }
            }
        }
        conn.disconnect()
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        BufferedInputStream(file.inputStream()).use { input ->
            val buf = ByteArray(32 * 1024)
            var read: Int
            while (input.read(buf).also { read = it } != -1) md.update(buf, 0, read)
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** 解压 tar.bz2，逐条目校验路径，防目录穿越 */
    private fun extract(archive: File, dest: File) {
        dest.mkdirs()
        BZip2CompressorInputStream(BufferedInputStream(archive.inputStream())).use { bz ->
            TarArchiveInputStream(bz).use { tar ->
                var entry = tar.nextTarEntry
                while (entry != null) {
                    val safeName = entry.name.replace('\\', '/')
                        .split('/').filter { it !in listOf(".", "..") }.joinToString("/")
                    if (safeName.isNotEmpty()) {
                        val out = File(dest, safeName)
                        if (entry.isDirectory) {
                            out.mkdirs()
                        } else {
                            out.parentFile?.mkdirs()
                            FileOutputStream(out).use { o ->
                                val buf = ByteArray(32 * 1024)
                                var read: Int
                                while (tar.read(buf).also { read = it } != -1) o.write(buf, 0, read)
                            }
                        }
                    }
                    entry = tar.nextTarEntry
                }
            }
        }
    }

    /** 删除语音包（设置页「释放空间」用） */
    fun delete(context: Context) {
        NeuralTts.invalidate("aishell3")
        packDir(context).deleteRecursively()
        prefs(context).edit().remove(KEY_SPEAKERS).remove(KEY_MAIN_SID)
            .remove(KEY_DIALOGUE_SID).apply()
        state = DownloadState()
    }
}
