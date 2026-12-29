package com.luogen.weavechat.ui3;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;

/**
 * ui3 视觉规范：以「纸」为底 —— 浅色是米白纸面，深色是石墨纸面。
 * 主色只用一个墨绿，用面的层次和留白撑起空间，不靠大面积渐变。
 */
public class Theme {

    public static boolean dark = false;

    /** 画布 / 卡片 / 次级卡片 */
    public static int BG, SURF, SURF2;
    /** 细线 */
    public static int LINE;
    /** 主文字 / 次文字 */
    public static int INK, SUB;
    /** 主色 / 主色淡底 / 主色上的文字 */
    public static int ACCENT, ACCENT_SOFT, ON_ACCENT;
    /** 危险 */
    public static int DANGER, DANGER_SOFT;
    /** 气泡 */
    public static int OUT_BG, OUT_LINE, IN_BG, IN_LINE;

    static {
        refresh();
    }

    public static void refresh() {
        if (dark) {
            BG = 0xFF0C0D0F;
            SURF = 0xFF16181B;
            SURF2 = 0xFF1D2024;
            LINE = 0xFF272B30;
            INK = 0xFFF0EEE8;
            SUB = 0xFF8E9099;
            ACCENT = 0xFF5FD3AE;
            ACCENT_SOFT = 0xFF16302A;
            ON_ACCENT = 0xFF06130F;
            DANGER = 0xFFE2705F;
            DANGER_SOFT = 0xFF2E1A17;
            OUT_BG = 0xFF1B3A32;
            OUT_LINE = 0xFF2A5749;
            IN_BG = 0xFF191C20;
            IN_LINE = 0xFF272B30;
        } else {
            BG = 0xFFF6F4EF;
            SURF = 0xFFFFFFFF;
            SURF2 = 0xFFEFEDE6;
            LINE = 0xFFE5E1D6;
            INK = 0xFF191817;
            SUB = 0xFF8B857A;
            ACCENT = 0xFF16795E;
            ACCENT_SOFT = 0xFFE2F0E9;
            ON_ACCENT = 0xFFFFFFFF;
            DANGER = 0xFFB8412F;
            DANGER_SOFT = 0xFFF7E7E3;
            OUT_BG = 0xFFE2F0E9;
            OUT_LINE = 0xFFC9E2D8;
            IN_BG = 0xFFFFFFFF;
            IN_LINE = 0xFFE7E3D9;
        }
    }

    public static void load(Context c) {
        dark = "dark".equals(c.getSharedPreferences("weavechat", Context.MODE_PRIVATE)
                .getString("theme", "light"));
        refresh();
    }

    public static void save(Context c, boolean isDark) {
        dark = isDark;
        c.getSharedPreferences("weavechat", Context.MODE_PRIVATE).edit()
                .putString("theme", isDark ? "dark" : "light").apply();
        refresh();
    }

    /** 状态栏 / 导航栏跟随主题，浅色用深色图标 */
    public static void window(android.app.Activity a) {
        android.view.Window w = a.getWindow();
        w.setStatusBarColor(BG);
        w.setNavigationBarColor(SURF);
        android.view.View d = w.getDecorView();
        int flags = d.getSystemUiVisibility();
        int light = android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                | android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        d.setSystemUiVisibility(dark ? (flags & ~light) : (flags | light));
    }

    public static int dp(Context c, float v) {
        return (int) (v * c.getResources().getDisplayMetrics().density + 0.5f);
    }

    public static int alpha(int color, float a) {
        return (color & 0x00FFFFFF) | (((int) (a * 255)) << 24);
    }

    public static int mix(int a, int b, float t) {
        int aa = (int) (Color.alpha(a) + (Color.alpha(b) - Color.alpha(a)) * t);
        int rr = (int) (Color.red(a) + (Color.red(b) - Color.red(a)) * t);
        int gg = (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * t);
        int bb = (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * t);
        return Color.argb(aa, rr, gg, bb);
    }

    public static GradientDrawable round(int color, Context c, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    public static GradientDrawable stroke(int fill, Context c, float radiusDp, int line, float widthDp) {
        GradientDrawable d = round(fill, c, radiusDp);
        d.setStroke(Math.max(1, dp(c, widthDp)), line);
        return d;
    }

    /** 卡片：面 + 发丝边，不用阴影，靠边线分层 */
    public static GradientDrawable card(Context c) {
        return stroke(SURF, c, 20, LINE, 0.8f);
    }

    /** 页面底色 */
    public static GradientDrawable canvas() {
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{BG, BG, mix(BG, SURF2, 0.35f)});
    }

    /** 主按钮 */
    public static GradientDrawable solid(int color, Context c) {
        return round(color, c, 26);
    }
}
