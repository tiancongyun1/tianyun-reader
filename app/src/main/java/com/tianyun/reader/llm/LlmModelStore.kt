package com.tianyun.reader.llm

import android.app.ActivityManager
import android.content.Context
import com.tianyun.reader.net.Downloader
import com.tianyun.reader.net.Mirrors
import java.io.File

/**
 * 端侧模型：两档可选 + 多源下载 + 断点续传。
 *
 * 为什么分两档：1.7B INT4 要 932MB、加载后常驻 2.5-3.2GB，8GB 手机和听书抢内存会崩；
 * 0.6B INT4 只有 327MB、常驻约 1GB，解释生词、判断场景/说话人这类任务完全够用。
 * 默认给轻量档，想要更完整的摘要在设置里升到标准档。
 *
 * 体积与 SHA-256 取自 HuggingFace 仓库的 LFS 元数据，下完逐字节校验，
 * 校验不过就换线路重下，绝不把半成品交给推理引擎。
 */
object LlmModelStore {

    data class Spec(
        val id: String,
        val label: String,
        val repo: String,
        val fileName: String,
        val bytes: Long,
        val sha256: String,
        val hint: String
    ) {
        val path: String get() = "$repo/resolve/main/$fileName"
    }

    /** 轻量档：327MB，常驻约 1GB，速度快，日常够用 */
    val LIGHT = Spec(
        id = "qwen3-0.6b-int4",
        label = "轻量 · Qwen3-0.6B INT4",
        repo = "litert-community/Qwen3-0.6B",
        fileName = "Qwen3-0.6B_dynamic_wi4b32_afp32.litertlm",
        bytes = 343_490_560L,
        sha256 = "bf1aba9ce8d963124407353c6aa4cbf72eba78db21ae133de983eac672ce83e0",
        hint = "327MB · 运行约 1GB 内存 · 解释生词/判断场景足够，推荐"
    )

    /** 标准档：932MB，常驻 2.5-3.2GB，摘要与长句更稳 */
    val STANDARD = Spec(
        id = "qwen3-1.7b-int4",
        label = "标准 · Qwen3-1.7B INT4",
        repo = "litert-community/Qwen3-1.7B",
        fileName = "Qwen3-1.7B_dynamic_wi4b32_afp32.litertlm",
        bytes = 977_184_032L,
        sha256 = "2a72330b504a6596d53a2c00923c57173b10f1b83e6a541213ffec08d1fc5de8",
        hint = "932MB · 运行约 3GB 内存 · 摘要更完整，低内存机型慎用"
    )

    val ALL = listOf(LIGHT, STANDARD)

    data class DownloadState(
        val downloading: Boolean = false,
        val progress: Int = 0,
        val bytes: Long = 0L,
        val total: Long = 0L,
        val speed: Long = 0L,
        val source: String = "",
        val specId: String = "",
        val done: Boolean = false,
        val error: String = ""
    )

    private const val PREFS = "llm_model"
    private const val KEY_SPEC = "spec_id"

    @Volatile
    var state = DownloadState()
        private set

    @Volatile
    private var cancelled = false

    fun cancel() {
        cancelled = true
    }

    fun file(context: Context, spec: Spec): File =
        File(File(context.filesDir, "llm"), spec.fileName)

    /** 用户选的那档（未选过默认轻量） */
    fun current(context: Context): Spec {
        val id = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY_SPEC, LIGHT.id)
        return ALL.firstOrNull { it.id == id } ?: LIGHT
    }

    fun setCurrent(context: Context, spec: Spec) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_SPEC, spec.id).apply()
    }

    fun isReady(context: Context, spec: Spec): Boolean {
        val f = file(context, spec)
        return f.exists() && f.length() == spec.bytes
    }

    /** 已下载且完整的模型（优先用户选的那档，其次任意一档） */
    fun readySpec(context: Context): Spec? {
        val cur = current(context)
        if (isReady(context, cur)) return cur
        return ALL.firstOrNull { isReady(context, it) }
    }

    fun readyFile(context: Context): File? = readySpec(context)?.let { file(context, it) }

    /** 阻塞调用，后台线程执行 */
    fun download(context: Context, spec: Spec) {
        if (state.downloading) return
        cancelled = false
        state = DownloadState(downloading = true, specId = spec.id, total = spec.bytes)
        val dest = file(context, spec)
        val result = Downloader.fetch(
            sources = Mirrors.huggingFace(context, spec.path),
            dest = dest,
            expectedBytes = spec.bytes,
            expectedSha256 = spec.sha256,
            onProgress = { p ->
                state = state.copy(
                    bytes = p.bytes,
                    total = if (p.total > 0) p.total else spec.bytes,
                    speed = p.speed,
                    source = p.source,
                    progress = (p.bytes * 99 / spec.bytes).toInt().coerceIn(0, 99)
                )
            },
            isCancelled = { cancelled }
        )
        state = when (result) {
            is Downloader.Result.Ok -> {
                setCurrent(context, spec)
                DownloadState(
                    downloading = false, progress = 100, done = true, specId = spec.id,
                    bytes = spec.bytes, total = spec.bytes
                )
            }
            is Downloader.Result.Fail -> DownloadState(
                downloading = false,
                error = result.reason,
                specId = spec.id,
                bytes = if (dest.exists()) dest.length() else 0L,
                total = spec.bytes
            )
        }
    }

    /**
     * 内存预警：按这档模型的实际常驻内存算，而不是一刀切 3GB。
     * 0.6B 约 1GB 起步，1.7B 约 2.6GB 起步（含 KV cache 与运行时）。
     */
    fun memoryWarning(context: Context, spec: Spec): String {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager ?: return ""
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        val needMb = if (spec.id == STANDARD.id) 2_600L else 1_100L
        val availMb = info.availMem / 1024 / 1024
        val totalMb = info.totalMem / 1024 / 1024
        if (availMb >= needMb) return ""
        return buildString {
            append("当前可用内存 ${availMb}MB，低于这档模型建议的 ${needMb}MB")
            if (spec.id == STANDARD.id && totalMb < 6_000) {
                append("（本机共 ${totalMb}MB，建议换轻量档）")
            }
            append("。加载可能失败或与听书抢内存，建议先关掉其他应用。")
        }
    }

    fun deleteAll(context: Context) {
        cancelled = true
        LlmEngine.close()
        ALL.forEach { file(context, it).delete() }
        File(context.filesDir, "llm").listFiles()?.forEach { it.delete() }
        state = DownloadState()
    }

    fun delete(context: Context, spec: Spec) {
        LlmEngine.close()
        file(context, spec).delete()
        state = DownloadState()
    }
}
