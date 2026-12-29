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
        startForeground(1, build())
        val core = Core.get(this)
        for (a in core.accounts.accounts()) {
            if (a.autoConnect) core.ensureBackend(a).connect()
        }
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

    override fun onDestroy() {
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CH = "svc"
    }
}
