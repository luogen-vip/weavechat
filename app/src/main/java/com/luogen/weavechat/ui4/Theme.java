package com.luogen.weavechat.ui4;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;

/**
 * ui4 视觉规范：不靠柔和阴影和大留白，靠硬边框、硬投影、方块头像和一块荧光色。
 * 所有面板都是「贴纸」：白底 + 1.4dp 墨线 + 右下 3dp 实心投影。
 */
public class Theme {

    public static boolean dark = false;

    /** 画布 / 面板 / 次级面板 */
    public static int BG, SURF, SURF2;
    /** 硬边框 / 柔和分隔线 */
    public static int LINE, LINE_SOFT;
    /** 主文字 / 次文字 */
    public static int INK, SUB;
    /** 主色 / 主色淡底 / 主色上的文字 */
    public static int ACCENT, ACCENT_SOFT, ON_ACCENT;
    /** 荧光副色，只给「自己的消息」和强调小块 */
    public static int POP, ON_POP;
    /** 危险 */
    public static int DANGER, DANGER_SOFT;
    /** 气泡 */
    public static int OUT_BG, OUT_LINE, IN_BG, IN_LINE;

    public static final Typeface BLACK = Typeface.create("sans-serif-black", Typeface.NORMAL);
    public static final Typeface BOLD = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public static final Typeface MONO = Typeface.MONOSPACE;

    static {
        refresh();
    }

    public static void refresh() {
        if (dark) {
            BG = 0xFF0A0B0E;
            SURF = 0xFF15171C;
            SURF2 = 0xFF1E2128;
            LINE = 0xFFE9EBF0;
            LINE_SOFT = 0xFF2C3038;
            INK = 0xFFF3F4F7;
            SUB = 0xFF9AA1AE;
            ACCENT = 0xFF6C86FF;
            ACCENT_SOFT = 0xFF202A4D;
            ON_ACCENT = 0xFF08090C;
            POP = 0xFFD8F24E;
            ON_POP = 0xFF0B0C0F;
            DANGER = 0xFFFF7A66;
            DANGER_SOFT = 0xFF3A1B16;
            OUT_BG = 0xFFD8F24E;
            OUT_LINE = 0xFF0B0C0F;
            IN_BG = 0xFF15171C;
            IN_LINE = 0xFFE9EBF0;
        } else {
            BG = 0xFFE9ECF1;
            SURF = 0xFFFFFFFF;
            SURF2 = 0xFFDDE2E9;
            LINE = 0xFF101319;
            LINE_SOFT = 0xFFC9D0DA;
            INK = 0xFF0D1015;
            SUB = 0xFF5B6472;
            ACCENT = 0xFF2F52FF;
            ACCENT_SOFT = 0xFFDCE2FF;
            ON_ACCENT = 0xFFFFFFFF;
            POP = 0xFFD9F25A;
            ON_POP = 0xFF0B0C0F;
            DANGER = 0xFFD93A20;
            DANGER_SOFT = 0xFFFBE2DD;
            OUT_BG = 0xFFD9F25A;
            OUT_LINE = 0xFF0D1015;
            IN_BG = 0xFFFFFFFF;
            IN_LINE = 0xFF0D1015;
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

    public static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    public static int alpha(int color, float a) {
        int al = Math.round(Color.alpha(color) * Math.max(0f, Math.min(1f, a)));
        return (color & 0x00FFFFFF) | (al << 24);
    }

    /** 纯色圆角 */
    public static GradientDrawable round(int color, Context c, float radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(c, radiusDp));
        return d;
    }

    /** 描边圆角（硬边框） */
    public static GradientDrawable stroke(int fill, Context c, float radiusDp, int line, float widthDp) {
        GradientDrawable d = round(fill, c, radiusDp);
        d.setStroke(Math.max(1, dp(c, widthDp)), line);
        return d;
    }

    /** 贴纸面板：底色 + 墨线 + 右下实心投影 */
    public static Drawable panel(Context c, int fill, int line, float radiusDp,
                                 float strokeDp, float offsetDp) {
        return new HardBg(c, fill, line, radiusDp, strokeDp, offsetDp);
    }


    /** 页面底色 */
    public static Drawable canvas() {
        return new android.graphics.drawable.ColorDrawable(BG);
    }

    /** 统一窗口外观：透明状态栏 + 深色图标 + 底色铺满 */
    public static void window(android.app.Activity a) {
        android.view.Window w = a.getWindow();
        // 启动/返回时先用画布底色铺满，别露出系统默认黑底；同时关掉窗口动画，
        // 返回不再“黑一下再出来”。
        w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(BG));
        w.setWindowAnimations(0);
        w.setStatusBarColor(android.graphics.Color.TRANSPARENT);
        w.setNavigationBarColor(BG);
        android.view.View v = w.getDecorView();
        int flags = android.view.View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | android.view.View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN;
        if (!dark) flags |= android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                | android.view.View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        v.setSystemUiVisibility(flags);
    }

    /** 描边 + 实心投影的小标签 */
    public static Drawable tag(Context c, int fill, float radiusDp) {
        return panel(c, fill, LINE, radiusDp, 1.2f, 2f);
    }

    public static Drawable panel(Context c) {
        return panel(c, SURF, LINE, 16, 1.4f, 3f);
    }

    public static class HardBg extends Drawable {
        private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF r = new RectF();
        private final float radius;
        private final float offset;

        HardBg(Context c, int fillColor, int lineColor, float radiusDp, float strokeDp, float offsetDp) {
            radius = dp(c, radiusDp);
            offset = dp(c, offsetDp);
            shadow.setColor(Theme.dark ? 0xFFE9EBF0 : 0xFF101319);
            shadow.setStyle(Paint.Style.FILL);
            fill.setColor(fillColor);
            fill.setStyle(Paint.Style.FILL);
            edge.setColor(lineColor);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(Math.max(1f, dp(c, strokeDp)));
        }

        @Override
        public void draw(Canvas canvas) {
            float pad = edge.getStrokeWidth() / 2f;
            r.set(pad, pad, getBounds().width() - pad - offset, getBounds().height() - pad - offset);
            canvas.drawRoundRect(r.left + offset, r.top + offset, r.right + offset, r.bottom + offset,
                    radius, radius, shadow);
            canvas.drawRoundRect(r, radius, radius, fill);
            canvas.drawRoundRect(r, radius, radius, edge);
        }

        @Override
        public void setAlpha(int a) {
            fill.setAlpha(a);
            edge.setAlpha(a);
            shadow.setAlpha(a);
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter cf) {
            fill.setColorFilter(cf);
            edge.setColorFilter(cf);
            shadow.setColorFilter(cf);
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.OPAQUE;
        }
    }
}
