package com.luogen.weavechat.ui3;

import android.app.Activity;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.WeakHashMap;

/**
 * 底部弹层。这一版彻底不用 Dialog —— 直接把遮罩和面板挂在 Activity 的内容层上，
 * 因此不存在 BadTokenException / requestFeature 崩溃，也不会有窗口泄漏。
 */
public class Sheet3 {

    private static final WeakHashMap<Activity, Sheet3> OPEN = new WeakHashMap<>();

    private final Activity act;
    private final FrameLayout layer;
    private final LinearLayout panel;
    private final LinearLayout body;
    private boolean closed;

    private Sheet3(Activity a) {
        act = a;
        layer = new FrameLayout(a);
        layer.setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        View scrim = new View(a);
        scrim.setBackgroundColor(0x66000000);
        scrim.setOnClickListener(v -> dismiss());
        layer.addView(scrim, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        panel = Ui.col(a);
        panel.setBackground(Theme.round(Theme.SURF, a, 24));
        panel.setPadding(0, Ui.dp(a, 8), 0, Ui.dp(a, 10));

        View handle = new View(a);
        handle.setBackground(Theme.round(Theme.alpha(Theme.SUB, 0.4f), a, 3));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(Ui.dp(a, 36), Ui.dp(a, 4));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.topMargin = Ui.dp(a, 2);
        hlp.bottomMargin = Ui.dp(a, 8);
        panel.addView(handle, hlp);

        ScrollView sv = new MaxScroll(a);
        sv.setVerticalScrollBarEnabled(false);
        body = Ui.col(a);
        sv.addView(body, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        panel.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.gravity = Gravity.BOTTOM;
        plp.leftMargin = Ui.dp(a, 10);
        plp.rightMargin = Ui.dp(a, 10);
        plp.bottomMargin = Ui.dp(a, 10);
        panel.setLayoutParams(plp);
        layer.addView(panel);
    }

    /** 内容再多也不超过屏幕 72%，超出部分内部滚动 */
    private static class MaxScroll extends ScrollView {
        MaxScroll(android.content.Context c) {
            super(c);
        }

        @Override
        protected void onMeasure(int w, int h) {
            int cap = (int) (getResources().getDisplayMetrics().heightPixels * 0.72f);
            int capped = MeasureSpec.makeMeasureSpec(cap, MeasureSpec.AT_MOST);
            super.onMeasure(w, capped);
        }
    }

    /** 开始编辑一个弹层（还没显示） */
    public static Sheet3 of(Activity a) {
        return new Sheet3(a);
    }

    public Sheet3 title(String t) {
        TextView v = Ui.title(act, t, 16, Theme.INK);
        v.setPadding(Ui.dp(act, 20), Ui.dp(act, 2), Ui.dp(act, 20), Ui.dp(act, 12));
        body.addView(v);
        return this;
    }

    public Sheet3 note(String t) {
        TextView v = Ui.text(act, t, 12.5f, Theme.SUB);
        v.setLineSpacing(Ui.dp(act, 4), 1f);
        v.setPadding(Ui.dp(act, 20), 0, Ui.dp(act, 20), Ui.dp(act, 10));
        body.addView(v);
        return this;
    }

    /** 分区标题，用于把菜单分成几段 */
    /** 塞入自定义内容（例如一个输入框） */
    public Sheet3 custom(View v) {
        body.addView(v);
        return this;
    }

    public Sheet3 group(String t) {
        TextView v = Ui.label(act, t);
        v.setPadding(Ui.dp(act, 20), Ui.dp(act, 12), Ui.dp(act, 20), Ui.dp(act, 6));
        body.addView(v);
        return this;
    }

    public Sheet3 item(Glyph g, String label, int color, Runnable action) {
        LinearLayout row = Ui.row(act);
        row.setPadding(Ui.dp(act, 20), Ui.dp(act, 13), Ui.dp(act, 20), Ui.dp(act, 13));
        if (g != null) {
            row.addView(Ui.icon(act, g, color, 20));
            View gap = new View(act);
            gap.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(act, 14), 1));
            row.addView(gap);
        }
        row.addView(Ui.title(act, label, 14.5f, color),
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Ui.tap(row, () -> {
            dismiss();
            if (action != null) Ui.guard(act, action);
        });
        body.addView(row);
        return this;
    }

    public Sheet3 item(String label, Runnable action) {
        return item(null, label, Theme.INK, action);
    }

    public Sheet3 danger(Glyph g, String label, Runnable action) {
        return item(g, label, Theme.DANGER, action);
    }

    public Sheet3 cancelRow() {
        View gap = new View(act);
        gap.setBackgroundColor(Theme.alpha(Theme.LINE, 0.8f));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, Ui.dp(act, 0.7f)));
        glp.topMargin = Ui.dp(act, 8);
        body.addView(gap, glp);
        TextView t = Ui.title(act, "取消", 14.5f, Theme.SUB);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, Ui.dp(act, 16), 0, Ui.dp(act, 12));
        Ui.tap(t, this::dismiss);
        body.addView(t);
        return this;
    }

    public void show() {
        ViewGroup root = act.findViewById(android.R.id.content);
        if (root == null || act.isFinishing()) return;
        root.addView(layer);
        OPEN.put(act, this);
        layer.setAlpha(0f);
        panel.setTranslationY(Ui.dp(act, 48));
        layer.animate().alpha(1f).setDuration(180).start();
        panel.animate().translationY(0).setDuration(220)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    public void dismiss() {
        if (closed) return;
        closed = true;
        if (OPEN.get(act) == this) OPEN.remove(act);
        ViewGroup parent = (ViewGroup) layer.getParent();
        if (parent == null) return;
        panel.animate().translationY(Ui.dp(act, 40)).setDuration(150).start();
        layer.animate().alpha(0f).setDuration(160).withEndAction(() -> {
            if (layer.getParent() != null) ((ViewGroup) layer.getParent()).removeView(layer);
        }).start();
    }

    /** 返回键先关弹层；返回 true 表示这次返回被弹层吃掉了 */
    public static boolean closeTop(Activity a) {
        Sheet3 s = OPEN.get(a);
        if (s == null || s.closed) return false;
        s.dismiss();
        return true;
    }
}
