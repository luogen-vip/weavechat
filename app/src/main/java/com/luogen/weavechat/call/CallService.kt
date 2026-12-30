package com.luogen.weavechat.call

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder

/** 通话期间保活：锁屏或切到其他 App 后，麦克风/网络不被系统立刻回收。 */
class CallService : Service() {
    override fun onCreate() {
        super.onCreate()
        CallNotifications.install(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val call = CallCenter.current
        if (call == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            startForeground(call.callId.hashCode(), CallNotifications.ongoing(this, call))
        } catch (_: Exception) {
            // Android 14 在后台启动麦克风前台服务可能被拒绝；Activity 仍然可见时通话继续。
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        fun start(ctx: Context) {
            try {
                val i = Intent(ctx, CallService::class.java)
                if (Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
            } catch (_: Exception) {
            }
        }

        fun stop(ctx: Context) {
            try { ctx.stopService(Intent(ctx, CallService::class.java)) } catch (_: Exception) {}
        }
    }
}
