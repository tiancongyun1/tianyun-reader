package com.tianyun.reader.tts

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.tianyun.reader.MainActivity
import com.tianyun.reader.R
import com.tianyun.reader.reader.ReaderActivity

/**
 * 听书前台服务：只做两件事——保活、通知栏控制。
 *
 * 有了它，收起听书面板、退出阅读页、甚至锁屏，朗读都不会断（这是用户明确要的）。
 */
class TtsService : Service(), TtsController.Listener {

    override fun onCreate() {
        super.onCreate()
        createChannel()
        TtsController.addListener(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY_PAUSE -> TtsController.toggle()
            ACTION_NEXT -> TtsController.next()
            ACTION_PREV -> TtsController.prev()
            ACTION_STOP -> TtsController.stop()
            else -> Unit
        }
        val s = TtsController.snapshot()
        startForeground(NOTIFICATION_ID, buildNotification(s))
        if (!s.playing && !s.paused && !s.loading) {
            stopSelf()
        }
        return START_STICKY
    }

    override fun onTtsChanged(snapshot: TtsController.Snapshot) {
        if (!snapshot.playing && !snapshot.paused && !snapshot.loading) {
            stopSelf()
            return
        }
        runCatching {
            val nm = getSystemService(NotificationManager::class.java)
            nm.notify(NOTIFICATION_ID, buildNotification(snapshot))
        }
    }

    override fun onDestroy() {
        TtsController.removeListener(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(CHANNEL_ID, "听书", NotificationManager.IMPORTANCE_LOW).apply {
            description = "朗读时显示播放控制"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun buildNotification(s: TtsController.Snapshot): Notification {
        val title = TtsController.bookTitle.ifEmpty { "天云书房" }
        val text = when {
            s.message.isNotEmpty() -> s.message
            s.total > 0 -> "第 ${s.paragraph + 1}/${s.total} 段"
            else -> "朗读中"
        }

        val playLabel = if (s.paused) "继续" else "暂停"
        val playIcon = if (s.paused) android.R.drawable.ic_media_play else android.R.drawable.ic_media_pause

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setContentIntent(openBookIntent())
            .addAction(android.R.drawable.ic_media_previous, "上一段", serviceIntent(ACTION_PREV, 2))
            .addAction(playIcon, playLabel, serviceIntent(ACTION_PLAY_PAUSE, 3))
            .addAction(android.R.drawable.ic_media_next, "下一段", serviceIntent(ACTION_NEXT, 4))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止", serviceIntent(ACTION_STOP, 5))

        if (s.total > 0) {
            builder.setProgress(s.total, s.paragraph.coerceIn(0, s.total), false)
        }
        return builder.build()
    }

    private fun serviceIntent(action: String, code: Int): PendingIntent {
        val intent = Intent(this, TtsService::class.java).setAction(action)
        return PendingIntent.getService(
            this, code, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun openBookIntent(): PendingIntent {
        val target = if (TtsController.bookPath.isNotEmpty()) {
            Intent(this, ReaderActivity::class.java).apply {
                putExtra(ReaderActivity.EXTRA_PATH, TtsController.bookPath)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP
            }
        } else {
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
        }
        return PendingIntent.getActivity(
            this, 1, target,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        const val ACTION_START = "com.tianyun.reader.tts.START"
        const val ACTION_PLAY_PAUSE = "com.tianyun.reader.tts.PLAY_PAUSE"
        const val ACTION_NEXT = "com.tianyun.reader.tts.NEXT"
        const val ACTION_PREV = "com.tianyun.reader.tts.PREV"
        const val ACTION_STOP = "com.tianyun.reader.tts.STOP"
        private const val CHANNEL_ID = "tianyun_tts"
        private const val NOTIFICATION_ID = 4101
    }
}
