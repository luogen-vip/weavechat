package com.luogen.weavechat.ui4

import android.app.Activity
import android.app.Application
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.view.WindowManager

/**
 * 环境光自动亮度：只在织语窗口内调整 `screenBrightness`，不申请 WRITE_SETTINGS，
 * 也不会改系统全局亮度。默认关闭，用户在外观设置里打开后才启动。
 */
object AutoBrightness : Application.ActivityLifecycleCallbacks, SensorEventListener {

    private var activity: Activity? = null
    private var sensorManager: SensorManager? = null
    private var light: Sensor? = null
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private val darkTick = object : Runnable {
        override fun run() {
            val a = activity ?: return
            if (Theme.syncAutoDark(a)) {
                // 自动深色只应该在跨过设定时间点时重建一次，不能每分钟都闪。
                a.recreate()
                return
            }
            handler.postDelayed(this, 60_000L)
        }
    }

    fun attach(a: Activity) {
        // 每次窗口创建时同步：关掉自动亮度要立刻恢复系统默认亮度，不能停留在旧值。
        if (!Theme.autoBrightness) {
            if (sensorManager != null) stop()
            activity = a
            reset(a)
            return
        }
        if (activity === a && sensorManager != null) return
        if (activity !== a) stop()
        activity = a
        val sm = a.getSystemService(android.content.Context.SENSOR_SERVICE) as? SensorManager
        sensorManager = sm
        light = sm?.getDefaultSensor(Sensor.TYPE_LIGHT)
        if (sm != null && light != null) {
            sm.registerListener(this, light, SensorManager.SENSOR_DELAY_NORMAL)
        }
    }

    private fun reset(a: Activity) {
        try {
            val lp = a.window.attributes
            lp.screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
            a.window.attributes = lp
        } catch (_: Throwable) {
        }
    }

    private fun stop() {
        sensorManager?.unregisterListener(this)
        sensorManager = null
        light = null
        activity?.let { reset(it) }
        activity = null
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!Theme.autoBrightness) return
        val a = activity ?: return
        val lux = event.values.firstOrNull() ?: return
        // 暗环境 0–40lx 用较暗；室内 40–300 适中；阳光/强光拉到高亮。夜里不会突然全亮。
        val b = when {
            lux <= 2f -> 0.08f
            lux <= 10f -> 0.14f
            lux <= 40f -> 0.24f
            lux <= 120f -> 0.40f
            lux <= 400f -> 0.60f
            lux <= 1200f -> 0.78f
            else -> 1.0f
        }
        try {
            val lp = a.window.attributes
            lp.screenBrightness = b
            a.window.attributes = lp
        } catch (_: Throwable) {
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    override fun onActivityResumed(a: Activity) {
        if (Theme.autoBrightness) {
            attach(a)
        } else {
            stop()
            // 自动亮度关闭时也要记住当前页面，自动深色的时间检查仍然要用。
            activity = a
            reset(a)
        }
        handler.removeCallbacks(darkTick)
        if (Theme.autoDark) handler.postDelayed(darkTick, 60_000L)
    }

    override fun onActivityPaused(a: Activity) {
        handler.removeCallbacks(darkTick)
        if (activity === a) stop()
    }

    override fun onActivityCreated(a: Activity, b: Bundle?) {}
    override fun onActivityStarted(a: Activity) {}
    override fun onActivityStopped(a: Activity) {}
    override fun onActivitySaveInstanceState(a: Activity, b: Bundle) {}
    override fun onActivityDestroyed(a: Activity) {
        if (activity === a) stop()
    }
}
