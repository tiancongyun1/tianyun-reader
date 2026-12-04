package com.tianyun.reader.net

import android.content.Context

/**
 * 下载线路表：国内优先、失败自动降级。
 *
 * 现状（2026 实测与社区反馈）：
 * - huggingface.co 在国内经常连不上或只有几十 KB/s，hf-mirror.com 可以到 MB/s 级
 * - github releases 直连同样慢，公共加速前缀（gh-proxy 等）能明显提速
 *
 * 线路是硬编码的公共地址，随时可能失效，所以：
 * 1) 每个文件都配 3 条以上线路，失败自动换下一条；
 * 2) 高级用户可以在设置里填自己的反代前缀，排在最前面；
 * 3) 下载过程会显示"正在用哪条线路"，坏了自己能看出来。
 */
object Mirrors {

    private const val PREFS = "download"
    private const val KEY_PREFIX = "custom_prefix"

    fun customPrefix(context: Context): String =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_PREFIX, "") ?: ""

    fun setCustomPrefix(context: Context, prefix: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_PREFIX, prefix.trim()).apply()
    }

    /** GitHub Release 资源：加速前缀 + 直连 */
    fun github(context: Context, url: String): List<Downloader.Source> {
        val out = mutableListOf<Downloader.Source>()
        val custom = customPrefix(context)
        if (custom.isNotEmpty()) out.add(Downloader.Source("自定义线路", join(custom, url)))
        out.add(Downloader.Source("gh-proxy 加速", "https://gh-proxy.com/$url"))
        out.add(Downloader.Source("ghfast 加速", "https://ghfast.top/$url"))
        out.add(Downloader.Source("GitHub 直连", url))
        return out
    }

    /** HuggingFace 资源（path 形如 litert-community/Qwen3-0.6B/resolve/main/x.litertlm） */
    fun huggingFace(context: Context, path: String): List<Downloader.Source> {
        val out = mutableListOf<Downloader.Source>()
        val custom = customPrefix(context)
        if (custom.isNotEmpty()) {
            out.add(Downloader.Source("自定义线路", join(custom, "https://huggingface.co/$path")))
        }
        out.add(Downloader.Source("HF 国内镜像", "https://hf-mirror.com/$path"))
        out.add(Downloader.Source("HuggingFace 官方", "https://huggingface.co/$path"))
        return out
    }

    private fun join(prefix: String, url: String): String =
        if (prefix.endsWith("/")) prefix + url else "$prefix/$url"
}
