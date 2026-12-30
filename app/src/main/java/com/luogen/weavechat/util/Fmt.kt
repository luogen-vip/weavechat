package com.luogen.weavechat.util

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object Fmt {
    // SimpleDateFormat 不是线程安全的；同步线程和 UI 线程会同时格式化时间。
    private val HM = ThreadLocal.withInitial { SimpleDateFormat("HH:mm", Locale.CHINA) }
    private val MD = ThreadLocal.withInitial { SimpleDateFormat("M月d日", Locale.CHINA) }
    private val YMD = ThreadLocal.withInitial { SimpleDateFormat("yyyy年M月d日", Locale.CHINA) }
    private val FULL = ThreadLocal.withInitial { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA) }

    @JvmStatic
    fun listTime(ts: Long): String {
        if (ts <= 0) return ""
        val now = Calendar.getInstance()
        val c = Calendar.getInstance()
        c.timeInMillis = ts
        if (sameDay(now, c)) return HM.get().format(Date(ts))
        val y = now.clone() as Calendar
        y.add(Calendar.DAY_OF_YEAR, -1)
        if (sameDay(y, c)) return "昨天"
        if (now.get(Calendar.YEAR) == c.get(Calendar.YEAR)) return MD.get().format(Date(ts))
        return YMD.get().format(Date(ts))
    }

    @JvmStatic
    fun chatTime(ts: Long): String {
        if (ts <= 0) return ""
        val now = Calendar.getInstance()
        val c = Calendar.getInstance()
        c.timeInMillis = ts
        val hm = HM.get().format(Date(ts))
        if (sameDay(now, c)) return hm
        val y = now.clone() as Calendar
        y.add(Calendar.DAY_OF_YEAR, -1)
        if (sameDay(y, c)) return "昨天 $hm"
        if (now.get(Calendar.YEAR) == c.get(Calendar.YEAR)) return MD.get().format(Date(ts)) + " " + hm
        return YMD.get().format(Date(ts)) + " " + hm
    }

    @JvmStatic
    fun fullTime(ts: Long): String = FULL.get().format(Date(ts))

    private fun sameDay(a: Calendar, b: Calendar): Boolean =
        a.get(Calendar.YEAR) == b.get(Calendar.YEAR) &&
            a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR)

    @JvmStatic
    fun size(bytes: Long): String {
        if (bytes < 1024) return "$bytes B"
        if (bytes < 1024 * 1024) return String.format(Locale.CHINA, "%.1f KB", bytes / 1024f)
        return String.format(Locale.CHINA, "%.1f MB", bytes / 1024f / 1024f)
    }
}
