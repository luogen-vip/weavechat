package com.luogen.weavechat.util

import android.os.SystemClock

/** 轻量耗时记录：只记最近一次，不写日志、不上传，给「运行诊断」看。 */
object Perf {
    private val LAST = LinkedHashMap<String, Long>()
    private val PENDING = java.util.concurrent.ConcurrentHashMap<String, Long>()

    @JvmStatic
    fun start(key: String) {
        PENDING[key] = SystemClock.uptimeMillis()
    }

    @JvmStatic
    fun stop(key: String) {
        val t = PENDING.remove(key) ?: return
        synchronized(LAST) {
            LAST[key] = SystemClock.uptimeMillis() - t
        }
    }

    @JvmStatic
    fun mark(key: String, ms: Long) {
        synchronized(LAST) {
            LAST[key] = ms
        }
    }

    @JvmStatic
    fun report(): String {
        val sb = StringBuilder()
        synchronized(LAST) {
            if (LAST.isEmpty()) return "还没有记录。先进出一个会话，再回来看。"
            for ((k, v) in LAST) {
                sb.append(k).append("：").append(v).append(" ms\n")
            }
        }
        val stalls: List<String>
        synchronized(STALLS) { stalls = STALLS.toList() }
        if (stalls.isNotEmpty()) {
            sb.append("\n最近几次主线程被卡住超过半秒的地方（最上面是最新一次）：\n")
            for (s in stalls) sb.append(s).append('\n')
        }
        sb.append("\n这些是点击到页面真正建好/刷新的时间。\n")
        sb.append("如果「返回收件箱」很大，问题在收件箱；如果「进入会话」很大，问题在会话页。")
        return sb.toString()
    }

    // ---------------- 主线程卡顿检测 ----------------
    private const val STALL_MS = 500L
    private val STALLS = ArrayDeque<String>()
    @Volatile private var lastFrame = SystemClock.uptimeMillis()
    @Volatile private var started = false

    private class FrameTick : Runnable {
        override fun run() {
            lastFrame = SystemClock.uptimeMillis()
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(this, 500L)
        }
    }

    @JvmStatic
    fun watchMain() {
        if (started) return
        started = true
        android.os.Handler(android.os.Looper.getMainLooper()).post(FrameTick())
        Thread({
            var busy = false
            while (true) {
                try {
                    Thread.sleep(250L)
                } catch (_: InterruptedException) {
                    return@Thread
                }
                val gap = SystemClock.uptimeMillis() - lastFrame
                if (gap >= STALL_MS) {
                    if (!busy) {
                        busy = true
                        record(gap)
                    }
                } else busy = false
            }
        }, "stall-watch").apply { isDaemon = true }.start()
    }

    private fun record(gap: Long) {
        val sb = StringBuilder()
        sb.append("· 卡住约 ").append(Math.round(gap / 100.0) / 10.0).append(" 秒，主线程当时在执行：")
        var shown = 0
        for (f in android.os.Looper.getMainLooper().thread.stackTrace) {
            val cn = f.className
            if (cn.startsWith("android.") || cn.startsWith("java.") || cn.startsWith("kotlin.") ||
                cn.startsWith("com.android.") || cn.startsWith("dalvik.") || cn.startsWith("libcore.")
            ) continue
            sb.append("\n    ").append(cn.substring(cn.lastIndexOf('.') + 1)).append('.')
                .append(f.methodName).append(':').append(f.lineNumber)
            shown++
            if (shown >= 6) break
        }
        if (shown == 0) sb.append("\n    （系统内部调用，没有应用代码帧）")
        synchronized(STALLS) {
            STALLS.addFirst(sb.toString())
            while (STALLS.size > 8) STALLS.removeLast()
        }
    }
}
