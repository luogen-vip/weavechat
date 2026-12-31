package com.luogen.weavechat.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.luogen.weavechat.R
import com.luogen.weavechat.core.Core
import com.luogen.weavechat.ui4.MapActivity
import com.luogen.weavechat.util.Fmt
import com.luogen.weavechat.util.LocationHelper

/**
 * 实时位置共享的前台服务：只负责按固定间隔把位置推给对方，
 * 不依赖地图页面是否还开着。页面关掉、App 退到后台，共享仍然继续，直到用户停止或到期。
 */
class LiveLocationService : Service() {

    companion object {
        const val ACTION_STOP = "com.luogen.weavechat.LIVE_STOP"
        private const val CH = "live_location"
        private const val NID = 0x4C495645

        fun start(c: Context, accountId: String, peerId: String, liveId: String, minutes: Int) {
            val i = Intent(c, LiveLocationService::class.java)
                .putExtra("account", accountId)
                .putExtra("peer", peerId)
                .putExtra("liveId", liveId)
                .putExtra("minutes", minutes)
            if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i)
        }

        /** 页面主动停止：先由桌面/地图层把停止事件发出去，这里只收掉前台服务和定位监听。 */
        fun stop(c: Context) {
            try { c.stopService(Intent(c, LiveLocationService::class.java)) } catch (_: Exception) {}
        }

        fun stopWithEvent(c: Context, accountId: String, peerId: String, liveId: String) {
            val i = Intent(c, LiveLocationService::class.java)
                .setAction(ACTION_STOP)
                .putExtra("account", accountId)
                .putExtra("peer", peerId)
                .putExtra("liveId", liveId)
            try { c.startService(i) } catch (_: Exception) {}
        }
    }

    private lateinit var core: Core
    private var accountId = ""
    private var peerId = ""
    private var liveId = ""
    private var expiresAt = 0L
    private var lastSend = 0L
    private var started = false
    private val main = Handler(Looper.getMainLooper())
    private var lm: LocationManager? = null
    private var listener: LocationListener? = null

    private val expiry = Runnable {
        finishShare()
    }

    override fun onCreate() {
        super.onCreate()
        core = Core.get(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            val a = intent.getStringExtra("account") ?: accountId
            val p = intent.getStringExtra("peer") ?: peerId
            val l = intent.getStringExtra("liveId") ?: liveId
            if (a.isNotEmpty() && p.isNotEmpty() && l.isNotEmpty()) stopEvent(a, p, l)
            stopSelf()
            return START_NOT_STICKY
        }
        accountId = intent?.getStringExtra("account") ?: accountId
        peerId = intent?.getStringExtra("peer") ?: peerId
        liveId = intent?.getStringExtra("liveId") ?: liveId
        if (intent != null) {
            val minutes = intent.getIntExtra("minutes", 60)
            expiresAt = System.currentTimeMillis() + minutes.coerceIn(1, 24 * 60) * 60_000L
        } else if (expiresAt <= 0) {
            expiresAt = System.currentTimeMillis() + 60 * 60_000L
        }
        if (accountId.isEmpty() || peerId.isEmpty() || liveId.isEmpty()) {
            stopSelf()
            return START_NOT_STICKY
        }
        startNotification("正在共享实时位置", "等待定位…")
        if (!started) {
            started = true
            main.postDelayed(expiry, (expiresAt - System.currentTimeMillis()).coerceAtLeast(1000L))
            begin()
        }
        return START_STICKY
    }

    private fun begin() {
        val acc = core.accounts.get(accountId)
        if (acc == null) {
            stopSelf()
            return
        }
        if (core.stateOf(acc.id) != Core.ST_ONLINE && core.stateOf(acc.id) != Core.ST_CONNECTING) {
            try { core.connect(acc) } catch (_: Exception) {}
        }
        lm = getSystemService(Context.LOCATION_SERVICE) as? LocationManager
        val cached = LocationHelper.last(this)
        if (cached != null) push(cached)
        if (!LocationHelper.hasPermission(this)) {
            startNotification("实时位置共享中", "缺少定位权限，暂时无法更新")
            return
        }
        listener = object : LocationListener {
            override fun onLocationChanged(location: Location) {
                push(location)
            }
            override fun onProviderEnabled(provider: String) {}
            override fun onProviderDisabled(provider: String) {}
            @Deprecated("Deprecated in Java")
            override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
        }
        try {
            for (p in listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)) {
                try {
                    if (lm?.isProviderEnabled(p) == true) {
                        lm?.requestLocationUpdates(p, 15_000L, 8f, listener!!, Looper.getMainLooper())
                    }
                } catch (_: Exception) {
                }
            }
        } catch (_: SecurityException) {
            startNotification("实时位置共享中", "缺少定位权限，暂时无法更新")
        }
        // 网络定位经常 15 秒才给一次；到 25 秒还没有任何位置，就在通知里说清楚，不假装有坐标。
        main.postDelayed({
            if (lastSend == 0L) startNotification("实时位置共享中", "正在等待 GPS / 网络定位…")
        }, 25_000)
    }

    private fun push(loc: Location) {
        val now = System.currentTimeMillis()
        if (now - lastSend < 8_000) return
        lastSend = now
        val acc = core.accounts.get(accountId) ?: return
        val s = core.db.session(accountId, peerId) ?: return
        // 不在地图服务里同步调用 Geocoder；坐标本身是准的，地址由地图页在线反查。
        val addr = String.format(java.util.Locale.US, "%.5f, %.5f", loc.latitude, loc.longitude)
        core.pushLiveLocation(
            acc, s, liveId, loc.latitude, loc.longitude,
            if (loc.hasAccuracy()) loc.accuracy.toDouble() else 0.0,
            true, expiresAt
        )
        val left = ((expiresAt - now) / 60_000L).coerceAtLeast(0)
        startNotification(
            "实时位置共享中",
            (if (addr.isEmpty()) String.format(java.util.Locale.US, "%.5f, %.5f", loc.latitude, loc.longitude) else addr) +
                " · 更新于 " + Fmt.chatTime(now) + " · 剩余约 " + left + " 分钟"
        )
    }

    private fun finishShare() {
        val acc = core.accounts.get(accountId)
        val s = core.db.session(accountId, peerId)
        if (acc != null && s != null) {
            val name = if (acc.displayName.isEmpty()) acc.shortName() else acc.displayName
            try {
                core.stopLiveLocation(acc, s, liveId, acc.userId, name)
            } catch (_: Exception) {}
        }
        stopSelf()
    }

    private fun stopEvent(a: String, p: String, l: String) {
        val acc = core.accounts.get(a) ?: return
        val s = core.db.session(a, p) ?: return
        val name = if (acc.displayName.isEmpty()) acc.shortName() else acc.displayName
        try { core.stopLiveLocation(acc, s, l, acc.userId, name) } catch (_: Exception) {}
    }

    private fun startNotification(title: String, text: String) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (Build.VERSION.SDK_INT >= 26) {
            val ch = NotificationChannel(CH, "实时位置共享", NotificationManager.IMPORTANCE_LOW)
            ch.setShowBadge(false)
            nm.createNotificationChannel(ch)
        }
        val open = Intent(this, MapActivity::class.java)
            .putExtra("account", accountId)
            .putExtra("peer", peerId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val pi = PendingIntent.getActivity(
            this, NID, open,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stop = Intent(this, LiveLocationService::class.java)
            .setAction(ACTION_STOP)
            .putExtra("account", accountId)
            .putExtra("peer", peerId)
            .putExtra("liveId", liveId)
        val stopPi = PendingIntent.getService(
            this, NID + 1, stop,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CH) else Notification.Builder(this)
        b.setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(pi)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(Notification.CATEGORY_SERVICE)
            .addAction(
                Notification.Action.Builder(
                    Icon.createWithResource(this, R.drawable.ic_notification),
                    "停止共享", stopPi
                ).build()
            )
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NID, b.build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NID, b.build())
        }
    }

    override fun onDestroy() {
        main.removeCallbacksAndMessages(null)
        try { listener?.let { lm?.removeUpdates(it) } } catch (_: Exception) {}
        listener = null
        super.onDestroy()
    }
}
