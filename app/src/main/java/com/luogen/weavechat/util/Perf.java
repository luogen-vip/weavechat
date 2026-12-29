package com.luogen.weavechat.util;

import android.os.SystemClock;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 轻量耗时记录：只记最近一次，不写日志、不上传，给「运行诊断」看。 */
public final class Perf {
    private static final Map<String, Long> LAST = new LinkedHashMap<>();
    private static final Map<String, Long> PENDING = new ConcurrentHashMap<>();

    private Perf() {
    }

    public static void start(String key) {
        PENDING.put(key, SystemClock.uptimeMillis());
    }

    public static void stop(String key) {
        Long t = PENDING.remove(key);
        if (t == null) return;
        synchronized (LAST) {
            LAST.put(key, SystemClock.uptimeMillis() - t);
        }
    }

    public static void mark(String key, long ms) {
        synchronized (LAST) {
            LAST.put(key, ms);
        }
    }

    public static String report() {
        StringBuilder sb = new StringBuilder();
        synchronized (LAST) {
            if (LAST.isEmpty()) return "还没有记录。先进出一个会话，再回来看。";
            for (Map.Entry<String, Long> e : LAST.entrySet()) {
                sb.append(e.getKey()).append("：").append(e.getValue()).append(" ms\n");
            }
        }
        sb.append("\n这些是点击到页面真正建好/刷新的时间。\n");
        sb.append("如果「返回收件箱」很大，问题在收件箱；如果「进入会话」很大，问题在会话页。");
        return sb.toString();
    }
}
