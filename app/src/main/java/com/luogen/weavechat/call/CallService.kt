package com.luogen.weavechat.call

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager

/** 通话期间保活：锁屏或切到其他 App 后，麦克风/网络不被系统立刻回收。 */
class CallService : Service() {
    private var wake: PowerManager.WakeLock? = null
    private val ticker = android.os.Handler(android.os.Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            val call = CallCenter.current
            if (call == null || call.ended) {
                ticker.removeCallbacks(this)
                return
            }
            CallNotifications.refresh(this@CallService, call)
            ticker.postDelayed(this, 1000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        CallNotifications.install(this)
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "weavechat:call").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {}
    }

    override fun onDestroy() {
        ticker.removeCallbacksAndMessages(null)
        try { stopForeground(STOP_FOREGROUND_REMOVE) } catch (_: Exception) {}
        try { wake?.takeIf { it.isHeld }?.release() } catch (_: Exception) {}
        wake = null
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val call = CallCenter.current
        if (call == null) {
            // 没有通话时也要先进入前台再退出，否则部分系统会报“没调用 startForeground”直接崩。
            try {
                startForeground(7001, CallNotifications.idle(this))
            } catch (_: Exception) {
            }
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val first = if (call.incoming && !call.answered) {
                CallNotifications.incoming(this, call)
            } else {
                CallNotifications.ongoing(this, call)
            }
            startForeground(call.callId.hashCode(), first)
        } catch (_: Exception) {
            // Android 14 在后台启动麦克风前台服务可能被拒绝；Activity 仍然可见时通话继续。
        }
        ticker.removeCallbacks(tick)
        ticker.post(tick)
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
