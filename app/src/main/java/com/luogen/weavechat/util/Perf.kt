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
        sb.append("\n这些是点击到页面真正建好/刷新的时间。\n")
        sb.append("如果「返回收件箱」很大，问题在收件箱；如果「进入会话」很大，问题在会话页。")
        return sb.toString()
    }
}
