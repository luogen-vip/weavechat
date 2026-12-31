package com.luogen.weavechat.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import com.luogen.weavechat.R
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.ui4.InboxActivity

/** 常驻前台服务：保持 Matrix /sync 与 XMPP 长连接，进程被系统回收后自动重启。 */
class LinkService : Service() {
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // startForegroundService 要求 5 秒内必须 startForeground，所以先起通知再判断。
        startForeground(1, build())
        val core = Core.get(this)
        val all = core.accounts.notifyOtherAccounts()
        val current = core.accounts.currentId()
        val list = core.accounts.accounts().filter {
            it.autoConnect && (all || it.id == current)
        }
        if (list.isEmpty()) {
            // 没有账号时不能留一条“正在后台保持连接”的常驻通知，也不能让系统一直拉起。
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        for (a in list) core.ensureBackend(a).connect()
        return START_STICKY
    }

    private fun build(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm != null) {
            val ch = NotificationChannel(CH, "连接保活", NotificationManager.IMPORTANCE_MIN)
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
        val i = Intent(this, InboxActivity::class.java)
        val pi = PendingIntent.getActivity(
            this, 0, i,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= 26) {
            Notification.Builder(this, CH)
        } else {
            Notification.Builder(this)
        }
        b.setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("织语正在后台保持连接")
            .setContentText("新消息会即时送达")
            .setOngoing(true)
            .setContentIntent(pi)
            .setPriority(Notification.PRIORITY_MIN)
        return b.build()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // 用户从最近任务里划掉 App 后，系统会回调这里；先尝试立刻重启，
        // 再挂一个 AlarmManager 兜底，避免被 ROM 直接冻结后就再也不连。
        try {
            val restart = Intent(applicationContext, LinkService::class.java)
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(restart) else startService(restart)
        } catch (_: Exception) {
        }
        try {
            val am = getSystemService(ALARM_SERVICE) as android.app.AlarmManager
            val pi = PendingIntent.getService(
                this, 7711,
                Intent(this, LinkService::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            am.set(
                android.app.AlarmManager.RTC_WAKEUP,
                System.currentTimeMillis() + 1500L, pi
            )
        } catch (_: Exception) {
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CH = "svc"
    }
}
