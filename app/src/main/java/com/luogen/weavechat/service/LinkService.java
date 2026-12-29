package com.luogen.weavechat.service;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.os.Build;
import android.os.IBinder;

import com.luogen.weavechat.R;
import com.luogen.weavechat.core.Account;
import com.luogen.weavechat.core.Core;
import com.luogen.weavechat.ui4.InboxActivity;

/** 常驻前台服务：保持 Matrix /sync 与 XMPP 长连接，进程被系统回收后自动重启。 */
public class LinkService extends Service {
    private static final String CH = "svc";

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(1, build());
        Core core = Core.get(this);
        for (Account a : core.accounts.accounts()) {
            if (a.autoConnect) core.ensureBackend(a).connect();
        }
        return START_STICKY;
    }

    private Notification build() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        if (nm != null) {
            NotificationChannel ch = new NotificationChannel(CH, "连接保活", NotificationManager.IMPORTANCE_MIN);
            ch.setShowBadge(false);
            nm.createNotificationChannel(ch);
        }
        Intent i = new Intent(this, InboxActivity.class);
        PendingIntent pi = PendingIntent.getActivity(this, 0, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(this, CH) : new Notification.Builder(this);
        b.setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("织语正在后台保持连接")
                .setContentText("新消息会即时送达")
                .setOngoing(true)
                .setContentIntent(pi)
                .setPriority(Notification.PRIORITY_MIN);
        return b.build();
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
