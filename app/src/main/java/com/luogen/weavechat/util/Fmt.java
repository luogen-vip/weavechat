package com.luogen.weavechat.util;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

public class Fmt {
    private static final SimpleDateFormat HM = new SimpleDateFormat("HH:mm", Locale.CHINA);
    private static final SimpleDateFormat MD = new SimpleDateFormat("M月d日", Locale.CHINA);
    private static final SimpleDateFormat YMD = new SimpleDateFormat("yyyy年M月d日", Locale.CHINA);

    public static String listTime(long ts) {
        if (ts <= 0) return "";
        Calendar now = Calendar.getInstance();
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ts);
        if (sameDay(now, c)) return HM.format(new Date(ts));
        Calendar y = (Calendar) now.clone();
        y.add(Calendar.DAY_OF_YEAR, -1);
        if (sameDay(y, c)) return "昨天";
        if (now.get(Calendar.YEAR) == c.get(Calendar.YEAR)) return MD.format(new Date(ts));
        return YMD.format(new Date(ts));
    }

    public static String chatTime(long ts) {
        if (ts <= 0) return "";
        Calendar now = Calendar.getInstance();
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(ts);
        String hm = HM.format(new Date(ts));
        if (sameDay(now, c)) return hm;
        Calendar y = (Calendar) now.clone();
        y.add(Calendar.DAY_OF_YEAR, -1);
        if (sameDay(y, c)) return "昨天 " + hm;
        if (now.get(Calendar.YEAR) == c.get(Calendar.YEAR)) return MD.format(new Date(ts)) + " " + hm;
        return YMD.format(new Date(ts)) + " " + hm;
    }

    public static String fullTime(long ts) {
        return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA).format(new Date(ts));
    }

    private static boolean sameDay(Calendar a, Calendar b) {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR)
                && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }

    public static String size(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(Locale.CHINA, "%.1f KB", bytes / 1024f);
        return String.format(Locale.CHINA, "%.1f MB", bytes / 1024f / 1024f);
    }
}
