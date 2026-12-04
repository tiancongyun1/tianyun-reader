package com.tianyun.reader.tts

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack

/**
 * 把合成出来的浮点采样写进 AudioTrack 播出去。
 *
 * 用 MODE_STATIC（整句一次写入）而不是流式：一句一般 2~8 秒，静态模式实现简单、
 * 不会出现写缓冲卡顿；暂停/继续直接调 AudioTrack 的 pause/play。
 */
class SpeechPlayer {

    @Volatile private var paused = false
    @Volatile private var aborted = false
    private var track: AudioTrack? = null

    /** 播放一句；返回 false 表示被 abort（停止/跳段）打断 */
    fun play(samples: FloatArray, sampleRate: Int): Boolean {
        if (samples.isEmpty()) return true
        val rate = if (sampleRate in 8000..48000) sampleRate else 22050
        val pcm = ShortArray(samples.size) { i ->
            (samples[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
        }

        val minBuffer = AudioTrack.getMinBufferSize(
            rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        val bytes = maxOf(minBuffer.coerceAtLeast(4096), pcm.size * 2)
        val t = try {
            AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(rate)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(bytes)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
        } catch (e: Throwable) {
            return true // 建不出来就跳过这句，别让整本书读不下去
        }

        track = t
        var written = 0
        while (written < pcm.size) {
            val n = try { t.write(pcm, written, pcm.size - written) } catch (e: Throwable) { -1 }
            if (n <= 0) break
            written += n
        }
        try { t.play() } catch (e: Throwable) { /* ignore */ }

        val totalMs = pcm.size * 1000L / rate
        var elapsed = 0L
        while (elapsed < totalMs + 120) {
            if (aborted) break
            if (paused) {
                runCatching { t.pause() }
                while (paused && !aborted) Thread.sleep(40)
                if (aborted) break
                runCatching { t.play() }
                continue // 暂停时长不计入播放进度
            }
            Thread.sleep(40)
            elapsed += 40
        }

        runCatching { t.stop() }
        runCatching { t.release() }
        track = null
        return !aborted
    }

    fun pause() {
        paused = true
        runCatching { track?.pause() }
    }

    fun resume() {
        paused = false
        runCatching { track?.play() }
    }

    /** 打断当前句（跳段/停止用） */
    fun abort() {
        aborted = true
        paused = false
        runCatching { track?.stop() }
    }

    fun reset() {
        aborted = false
        paused = false
    }

    val isPaused: Boolean get() = paused
}
