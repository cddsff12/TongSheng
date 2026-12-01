package com.tongsheng.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.tongsheng.app.MainActivity
import com.tongsheng.app.R
import com.tongsheng.app.TongShengApp

/**
 * 前台服务：保证息屏后不中断。
 *
 * 为什么必须有它：Android 会在 App 退到后台后限制麦克风访问，
 * 面对面聊天时手机放在桌上、屏幕自动熄灭是常态，
 * 没有前台服务的话，一息屏就断。
 *
 * ## ⚠️ Android 14 的硬要求
 * `foregroundServiceType="microphone"` 必须声明（清单里已声明），
 * 而且**必须从 Activity 前台启动**，不能在后台偷偷起。
 * 代码就是这么做的：用户点「开始」时由界面调 startForegroundService。
 *
 * 服务本身不持有流水线 —— 流水线是 AppContainer 里的单例，
 * 服务只负责「让进程活着」这一件事。职责分离，不容易出 bug。
 */
class TranslateService : Service() {

    companion object {
        private const val CHANNEL_ID = "tongsheng_running"
        private const val NOTIFICATION_ID = 1001
    }

    override fun onCreate() {
        super.onCreate()
        createChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = buildNotification()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }

        // START_STICKY：被系统杀掉后自己重启，用户体验上比「莫名其妙停了」好
        return START_STICKY
    }

    private fun buildNotification(): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("随身同传正在工作")
            .setContentText("正在收音并实时翻译，点此返回")
            .setSmallIcon(R.drawable.ic_notification)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openApp)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return

        val channel = NotificationChannel(
            CHANNEL_ID,
            "翻译进行中的常驻通知",
            NotificationManager.IMPORTANCE_LOW // LOW：不出声、不弹窗，只在通知栏待着
        ).apply {
            description = "显示翻译正在进行，避免系统把麦克风掐掉"
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    override fun onDestroy() {
        super.onDestroy()
        // 服务被销毁时顺手把流水线停掉，避免出现「麦克风还开着但没人管」的野状态
        runCatching {
            (application as TongShengApp).container.pipeline.stop()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
