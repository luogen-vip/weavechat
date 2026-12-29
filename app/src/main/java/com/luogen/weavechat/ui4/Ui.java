package com.luogen.weavechat.ui4;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.Color;
import android.content.Intent;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.text.Spannable;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.URLSpan;
import android.text.util.Linkify;
import java.util.regex.Pattern;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * ui4 构件工厂：硬边框、实心投影、方块头像、荧光强调。
 * 所有控件自绘，不套任何系统控件外观。
 */
public class Ui {

    public static final Typeface MED = Theme.BOLD;
    public static final Typeface REG = Typeface.create("sans-serif", Typeface.NORMAL);

    public static int dp(Context c, float v) {
        return Theme.dp(c, v);
    }

    /** 把任意 http/https/裸域名变成高亮链接，点击走内置 WebActivity，而不是跳出 App。 */
    public static void linkify(final TextView tv, final Context ctx) {
        CharSequence cs = tv.getText();
        if (!(cs instanceof Spannable)) return;
        Spannable sp = (Spannable) cs;
        // 先兜住不带 http:// 的裸域名；Android 自带 WEB_URLS 只认协议或 www.
        Pattern bare = Pattern.compile("(?i)(?<![\\w@])((?:[a-z0-9-]+\\.)+(?:com|org|net|io|cn|me|dev|app|xyz|co|tv|info|chat|social|moe|top|site|online|link)(?:/[^\\s，。；、）)]*)?)");
        Linkify.addLinks(sp, bare, "https://");
        Linkify.addLinks(sp, Linkify.WEB_URLS | Linkify.EMAIL_ADDRESSES);
        URLSpan[] spans = sp.getSpans(0, sp.length(), URLSpan.class);
        for (final URLSpan span : spans) {
            int start = sp.getSpanStart(span);
            int end = sp.getSpanEnd(span);
            String url = span.getURL();
            sp.removeSpan(span);
            sp.setSpan(new ClickableSpan() {
                @Override
                public void onClick(View widget) {
                    try {
                        Intent i = new Intent(ctx, WebActivity.class);
                        i.putExtra("url", url);
                        ctx.startActivity(i);
                    } catch (Exception ignored) {
                    }
                }

                @Override
                public void updateDrawState(TextPaint ds) {
                    ds.setColor(Theme.ACCENT);
                    ds.setUnderlineText(true);
                }
            }, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        tv.setMovementMethod(LinkMovementMethod.getInstance());
        tv.setHighlightColor(Color.TRANSPARENT);
    }

    /** 让内容避开状态栏、导航栏与刘海 */
    public static void insets(final View root) {
        root.setOnApplyWindowInsetsListener((v, ins) -> {
            int top = ins.getSystemWindowInsetTop();
            int bottom = ins.getSystemWindowInsetBottom();
            v.setPadding(0, top, 0, bottom);
            return ins;
        });
        root.requestApplyInsets();
    }

    // ---------------- 文字 ----------------

    public static TextView text(Context c, String s, float sp, int color) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        t.setTypeface(REG);
        t.setIncludeFontPadding(false);
        return t;
    }

    public static TextView title(Context c, String s, float sp, int color) {
        TextView t = text(c, s, sp, color);
        t.setTypeface(Theme.BOLD);
        return t;
    }

    /** 小节标签：等宽、全大写、加字距，像机器打出来的编号 */
    public static TextView label(Context c, String s) {
        TextView t = text(c, s, 9.5f, Theme.SUB);
        t.setTypeface(Theme.MONO);
        t.setAllCaps(true);
        t.setLetterSpacing(0.14f);
        return t;
    }

    /** 页面大标题：最重的一档字重 */
    public static TextView display(Context c, String s) {
        TextView t = text(c, s, 30, Theme.INK);
        t.setTypeface(Theme.BLACK);
        t.setLetterSpacing(-0.035f);
        return t;
    }

    /** 等宽小字，用于时间、ID、状态 */
    public static TextView mono(Context c, String s, float sp, int color) {
        TextView t = text(c, s, sp, color);
        t.setTypeface(Theme.MONO);
        return t;
    }

    // ---------------- 容器 ----------------

    public static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    public static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.HORIZONTAL);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    public static View spacer(Context c, float h) {
        View v = new View(c);
        v.setLayoutParams(new LinearLayout.LayoutParams(1, dp(c, h)));
        return v;
    }

    /** 柔和分隔线（贴在面板内部，不用硬黑） */
    public static View hair(Context c) {
        return hair(c, 0);
    }

    public static View hair(Context c, float insetDp) {
        View v = new View(c);
        v.setBackgroundColor(Theme.LINE_SOFT);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, dp(c, 0.8f)));
        lp.leftMargin = dp(c, insetDp);
        v.setLayoutParams(lp);
        return v;
    }

    /** 贴纸卡片：白底 + 墨线 + 右下实心投影 */
    public static LinearLayout card(Context c) {
        LinearLayout l = col(c);
        l.setBackground(Theme.panel(c));
        l.setClipToOutline(false);
        l.setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
        return l;
    }

    // ---------------- 动效 ----------------

    /** 按钮按下去：轻轻缩一下，像真的被按进纸面 */
    public static void tap(View v, Runnable onClick) {
        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.animate().scaleX(0.97f).scaleY(0.97f)
                            .setDuration(70).setInterpolator(new DecelerateInterpolator()).start();
                    break;
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_UP:
                    view.animate().scaleX(1f).scaleY(1f)
                            .setDuration(130).setInterpolator(new DecelerateInterpolator()).start();
                    break;
            }
            return false;
        });
        if (onClick != null) v.setOnClickListener(x -> runSafely(v, onClick));
    }

    /** 列表行：换成次级底色，不缩放；点击交给系统 OnClickListener，慢一点也不会被当成“长按”丢掉 */
    public static void press(View v, Runnable onClick) {
        final Drawable origin = v.getBackground();
        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.setBackgroundColor(Theme.alpha(Theme.SURF2, 0.75f));
                    break;
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_UP:
                    view.setBackground(origin);
                    break;
            }
            return false;
        });
        if (onClick != null) v.setOnClickListener(x -> runSafely(v, onClick));
    }

    /** 点任何按钮都不许把整个界面带走：出错只弹一句提示并写日志 */
    public static void runSafely(View v, Runnable r) {
        if (r == null) return;
        try {
            r.run();
        } catch (RuntimeException e) {
            android.util.Log.e("weavechat", "操作失败", e);
            Activity a = activityOf(v.getContext());
            if (a != null && !a.isFinishing()) {
                String msg = e.getMessage();
                notice(a, "这一步没成功：" + (TextUtils.isEmpty(msg) ? e.getClass().getSimpleName() : msg));
            }
        }
    }

    public static Activity activityOf(Context c) {
        Context cur = c;
        while (cur instanceof ContextWrapper) {
            if (cur instanceof Activity) return (Activity) cur;
            cur = ((ContextWrapper) cur).getBaseContext();
        }
        return null;
    }

    // ---------------- 图标 / 按钮 ----------------

    public static IconView icon(Context c, Glyph g, int color, float sizeDp) {
        IconView v = new IconView(c);
        v.glyph(g).color(color);
        v.setLayoutParams(new LinearLayout.LayoutParams(dp(c, sizeDp), dp(c, sizeDp)));
        return v;
    }

    public static LinearLayout iconButton(Context c, Glyph g, Runnable onClick) {
        return iconButton(c, g, Theme.INK, onClick);
    }

    public static LinearLayout iconButton(Context c, Glyph g, int color, Runnable onClick) {
        LinearLayout box = new LinearLayout(c);
        box.setGravity(Gravity.CENTER);
        IconView ic = new IconView(c);
        ic.glyph(g).color(color).stroke(2.2f);
        box.addView(ic, new LinearLayout.LayoutParams(dp(c, 21), dp(c, 21)));
        box.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 42), dp(c, 42)));
        tap(box, onClick);
        return box;
    }

    /** 实心主按钮：墨边 + 右下实心投影，按下去会缩 */
    public static TextView primary(Context c, String s, Runnable onClick) {
        TextView t = title(c, s, 15.5f, Theme.ON_ACCENT);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Theme.BLACK);
        t.setLetterSpacing(0.04f);
        t.setBackground(Theme.panel(c, Theme.ACCENT, Theme.LINE, 13, 1.5f, 4f));
        t.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 54)));
        tap(t, onClick);
        return t;
    }

    /** 次按钮：白底 + 墨线 + 实心投影 */
    public static TextView outline(Context c, String s, Runnable onClick) {
        TextView t = title(c, s, 15, Theme.INK);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Theme.BOLD);
        t.setBackground(Theme.panel(c, Theme.SURF, Theme.LINE, 13, 1.5f, 3f));
        t.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 50)));
        tap(t, onClick);
        return t;
    }

    /** 小方块按钮（列表右侧的“私聊 / 加入”） */
    public static TextView pill(Context c, String s, boolean filled, Runnable onClick) {
        TextView t = title(c, s, 12, filled ? Theme.ON_ACCENT : Theme.INK);
        t.setTypeface(Theme.BOLD);
        t.setGravity(Gravity.CENTER);
        t.setLetterSpacing(0.03f);
        t.setPadding(dp(c, 13), 0, dp(c, 13), 0);
        t.setBackground(filled
                ? Theme.panel(c, Theme.ACCENT, Theme.LINE, 9, 1.4f, 2.5f)
                : Theme.panel(c, Theme.SURF, Theme.LINE, 9, 1.4f, 2.5f));
        t.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(c, 32)));
        tap(t, onClick);
        return t;
    }

    /** 输入框：整块带墨边的方盒，标签在上，聚焦时边框变主色 */
    public static class Field {
        public final LinearLayout box;
        public final EditText edit;
        private final View line;
        private final Context c;
        private final String hint;

        Field(Context ctx, String label, String hintText) {
            c = ctx;
            hint = hintText;
            box = col(ctx);
            box.setBackground(Theme.panel(ctx, Theme.SURF, Theme.LINE, 12, 1.5f, 3f));
            box.setPadding(dp(ctx, 13), dp(ctx, 9), dp(ctx, 13), dp(ctx, 9));
            TextView lab = label(ctx, label);
            box.addView(lab);
            edit = new EditText(ctx);
            edit.setHint(hintText);
            edit.setTextColor(Theme.INK);
            edit.setHintTextColor(Theme.alpha(Theme.SUB, 0.75f));
            edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
            edit.setTypeface(REG);
            edit.setBackground(null);
            edit.setPadding(0, dp(ctx, 6), 0, dp(ctx, 4));
            edit.setSingleLine(true);
            edit.setInputType(InputType.TYPE_CLASS_TEXT);
            box.addView(edit);
            line = null;
            edit.setOnFocusChangeListener((v, has) -> box.setBackground(Theme.panel(ctx,
                    Theme.SURF, has ? Theme.ACCENT : Theme.LINE, 12, has ? 2f : 1.5f, 3f)));
        }

        public String value() {
            return edit.getText().toString().trim();
        }

        public void setText(String s) {
            edit.setText(s);
        }

        public void error() {
            box.setBackground(Theme.panel(c, Theme.SURF, Theme.DANGER, 12, 2f, 3f));
        }

        public void normal() {
            boolean f = edit.hasFocus();
            box.setBackground(Theme.panel(c, Theme.SURF, f ? Theme.ACCENT : Theme.LINE, 12,
                    f ? 2f : 1.5f, 3f));
        }

        public Field password() {
            edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            edit.setHint(hint);
            return this;
        }
    }

    public static Field field(Context c, String label, String hint) {
        return new Field(c, label, hint);
    }

    // ---------------- 自绘开关 ----------------

    public static class SwitchRow extends LinearLayout {
        public interface OnChange {
            void onChanged(boolean value);
        }

        private final SwitchView sw;
        private OnChange onChange;

        public SwitchRow(Context c, String title, String sub, boolean checked, boolean[] holder) {
            super(c);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(c, 16), dp(c, 13), dp(c, 14), dp(c, 13));
            LinearLayout mid = col(c);
            addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            mid.addView(title(c, title, 14.5f, Theme.INK));
            if (!TextUtils.isEmpty(sub)) {
                TextView s = text(c, sub, 11, Theme.SUB);
                s.setPadding(0, dp(c, 4), dp(c, 12), 0);
                mid.addView(s);
            }
            sw = new SwitchView(c);
            sw.checked = checked;
            addView(sw, new LinearLayout.LayoutParams(dp(c, 48), dp(c, 28)));
            setOnClickListener(v -> {
                sw.checked = !sw.checked;
                sw.invalidate();
                if (holder != null) holder[0] = sw.checked;
                if (onChange != null) onChange.onChanged(sw.checked);
            });
        }

        public SwitchRow onChange(OnChange cb) {
            onChange = cb;
            return this;
        }

        public boolean value() {
            return sw.checked;
        }
    }

    /** 方块开关：方轨道 + 方块滑块，选中是荧光色 */
    public static class SwitchView extends View {
        public boolean checked;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);

        public SwitchView(Context c) {
            super(c);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(Theme.dp(c, 1.6f));
            edge.setColor(Theme.LINE);
            knob.setColor(Theme.INK);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float r = Theme.dp(getContext(), 7);
            RectF box = new RectF(1, 1, w - 1, h - 1);
            fill.setColor(checked ? Theme.POP : (Theme.dark ? Theme.SURF2 : Theme.SURF));
            c.drawRoundRect(box, r, r, fill);
            c.drawRoundRect(box, r, r, edge);

            float ks = h - Theme.dp(getContext(), 10);
            float ky = (h - ks) / 2f;
            float kx = checked ? w - ks - Theme.dp(getContext(), 5) : Theme.dp(getContext(), 5);
            knob.setColor(checked ? Theme.ON_POP : Theme.alpha(Theme.SUB, 0.6f));
            c.drawRoundRect(new RectF(kx, ky, kx + ks, ky + ks), Theme.dp(getContext(), 4),
                    Theme.dp(getContext(), 4), knob);
        }
    }

    // ---------------- 分段控件 ----------------

    /** 分段控件：整块墨边盒子，选中的那格反白成墨色块 */
    public static class Seg extends View {
        private final String[] items;
        private int index;
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tx = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        public Runnable onPick;

        public Seg(Context c, String... items) {
            super(c);
            this.items = items;
            tx.setTypeface(Theme.BOLD);
            tx.setTextAlign(Paint.Align.CENTER);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(Theme.dp(c, 1.5f));
        }

        public void select(int i) {
            index = i;
            invalidate();
        }

        public int index() {
            return index;
        }

        private float itemW() {
            return getWidth() / (float) items.length;
        }

        @Override
        protected void onDraw(Canvas c) {
            float h = getHeight(), w = getWidth();
            float rad = Theme.dp(getContext(), 12);
            bg.setColor(Theme.SURF);
            c.drawRoundRect(new RectF(0, 0, w, h), rad, rad, bg);
            float x0 = index * itemW();
            fill.setColor(Theme.INK);
            c.drawRoundRect(new RectF(x0 + 2, 2, x0 + itemW() - 2, h - 2), rad - 2, rad - 2, fill);
            edge.setColor(Theme.LINE);
            c.drawRoundRect(new RectF(0, 0, w, h), rad, rad, edge);

            tx.setTextSize(Theme.dp(getContext(), 13.5f));
            for (int i = 0; i < items.length; i++) {
                tx.setColor(i == index ? Theme.BG : Theme.SUB);
                Paint.FontMetrics fm = tx.getFontMetrics();
                float by = h / 2f - (fm.ascent + fm.descent) / 2f;
                c.drawText(items[i], i * itemW() + itemW() / 2f, by, tx);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                int i = (int) Math.floor(e.getX() / itemW());
                if (i < 0) i = 0;
                if (i >= items.length) i = items.length - 1;
                if (i != index) {
                    index = i;
                    invalidate();
                    if (onPick != null) onPick.run();
                }
            }
            return true;
        }
    }

    // ---------------- 头像 ----------------

    /** 方块头像：硬边框 + 实心投影 + 强色块，首字母压在中间 */
    public static class Avatar extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotEdge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private String name = "";
        private boolean group;
        private boolean online;
        private boolean showDot;
        private android.graphics.Bitmap bmp;
        private final RectF box = new RectF();
        private final RectF shadowBox = new RectF();
        private final RectF dotBox = new RectF();
        private final Path clip = new Path();
        private final Paint bmpPaint = new Paint(Paint.FILTER_BITMAP_FLAG);

        private static final int[] PALETTE = {
                0xFF2F52FF, 0xFFE8452B, 0xFF0E9F6E, 0xFFB14BFF, 0xFF0E8FA3, 0xFFD98A00
        };

        public Avatar(Context c) {
            super(c);
            txt.setTextAlign(Paint.Align.CENTER);
            txt.setTypeface(Theme.BLACK);
            shadow.setColor(Theme.dark ? 0xFFE9EBF0 : 0xFF101319);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(Theme.dp(c, 1.6f));
            edge.setColor(Theme.dark ? 0xFF0A0B0E : 0xFF101319);
            dotEdge.setStyle(Paint.Style.STROKE);
            dotEdge.setStrokeWidth(Theme.dp(c, 1.6f));
            dotEdge.setColor(Theme.dark ? 0xFF0A0B0E : 0xFF101319);
        }

        public Avatar set(String name) {
            this.name = name == null ? "" : name;
            this.bmp = null;
            invalidate();
            return this;
        }

        public Avatar bitmap(android.graphics.Bitmap b) {
            bmp = b;
            invalidate();
            return this;
        }

        public Avatar group(boolean g) {
            group = g;
            invalidate();
            return this;
        }

        public Avatar online(boolean on) {
            online = on;
            showDot = on;
            invalidate();
            return this;
        }

        public Avatar dot(boolean show) {
            showDot = show;
            invalidate();
            return this;
        }

        private int indexFor(String s) {
            int h = 0;
            for (int i = 0; i < s.length(); i++) h = h * 31 + s.charAt(i);
            return Math.abs(h) % PALETTE.length;
        }

        @Override
        protected void onDraw(Canvas c) {
            float off = Theme.dp(getContext(), 2.4f);
            float w = getWidth() - off, h = getHeight() - off;
            float rad = Math.min(w, h) * 0.28f;
            box.set(0, 0, w, h);
            shadowBox.set(off, off, w + off, h + off);

            c.drawRoundRect(shadowBox, rad, rad, shadow);
            if (bmp != null) {
                clip.reset();
                clip.addRoundRect(box, rad, rad, Path.Direction.CW);
                c.save();
                c.clipPath(clip);
                c.drawBitmap(bmp, null, box, bmpPaint);
                c.restore();
            } else {
                fill.setColor(group ? Theme.INK : PALETTE[indexFor(name)]);
                c.drawRoundRect(box, rad, rad, fill);
                String s = group ? "#" : (name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase());
                txt.setColor(group ? Theme.BG : 0xFFFFFFFF);
                txt.setTextSize(Math.min(w, h) * (group ? 0.54f : 0.46f));
                Paint.FontMetrics fm = txt.getFontMetrics();
                c.drawText(s, w / 2f, h / 2f - (fm.ascent + fm.descent) / 2f, txt);
            }
            c.drawRoundRect(box, rad, rad, edge);

            if (showDot && !group) {
                float d = Math.max(w * 0.26f, Theme.dp(getContext(), 8));
                float dx = w - d * 0.55f, dy = h - d * 0.55f;
                dot.setColor(online ? Theme.POP : Theme.SURF2);
                dotBox.set(dx - d / 2, dy - d / 2, dx + d / 2, dy + d / 2);
                c.drawRoundRect(dotBox, d * 0.3f, d * 0.3f, dot);
                c.drawRoundRect(dotBox, d * 0.3f, d * 0.3f, dotEdge);
            }
        }
    }

    // ---------------- 气泡 ----------------

    /** 硬边气泡：墨线 + 右下实心投影，自己发的是荧光绿 */
    public static class BubbleBg extends android.graphics.drawable.Drawable {
        private final boolean out;
        private final float radiusPx;
        private final float off;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();

        public boolean outgoing() {
            return out;
        }

        public BubbleBg(Context c, boolean outgoing, float radiusDp) {
            out = outgoing;
            radiusPx = Theme.dp(c, radiusDp);
            off = Theme.dp(c, 2.4f);
            fill.setColor(out ? Theme.OUT_BG : Theme.IN_BG);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(Math.max(1, Theme.dp(c, 1.4f)));
            edge.setColor(out ? Theme.OUT_LINE : Theme.IN_LINE);
            shadow.setColor(Theme.dark ? 0xFFE9EBF0 : 0xFF101319);
            shadow.setAlpha(out ? 210 : 150);
        }

        @Override
        public void draw(Canvas c) {
            rect.set(getBounds());
            rect.right -= off;
            rect.bottom -= off;
            float inset = edge.getStrokeWidth() / 2f;
            rect.inset(inset, inset);
            path.reset();
            path.addRoundRect(rect, radiusPx, radiusPx, Path.Direction.CW);
            c.save();
            c.translate(off, off);
            c.drawPath(path, shadow);
            c.restore();
            c.drawPath(path, fill);
            c.drawPath(path, edge);
        }

        @Override
        public void setAlpha(int alpha) {
            fill.setAlpha(alpha);
            edge.setAlpha(alpha);
            shadow.setAlpha(alpha);
        }

        @Override
        public void setColorFilter(android.graphics.ColorFilter colorFilter) {
        }

        @Override
        public int getOpacity() {
            return android.graphics.PixelFormat.TRANSLUCENT;
        }
    }

    // ---------------- 轻提示 ----------------

    private static View noticeView;

    public static void notice(Activity a, String msg) {
        if (a == null || a.isFinishing() || a.isDestroyed()) return;
        ViewGroup root = a.findViewById(android.R.id.content);
        if (root == null) return;
        if (noticeView != null && noticeView.getParent() == root) root.removeView(noticeView);
        TextView t = text(a, msg, 13, Theme.BG);
        t.setTypeface(Theme.BOLD);
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(3);
        t.setPadding(dp(a, 18), dp(a, 12), dp(a, 18), dp(a, 12));
        t.setBackground(Theme.panel(a, Theme.INK, Theme.INK, 12, 1.4f, 3f));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = dp(a, 96);
        lp.leftMargin = dp(a, 24);
        lp.rightMargin = dp(a, 24);
        root.addView(t, lp);
        noticeView = t;
        t.setAlpha(0f);
        t.setTranslationY(dp(a, 10));
        t.animate().alpha(1f).translationY(0).setDuration(160).start();
        t.postDelayed(() -> {
            if (t.getParent() == null) return;
            t.animate().alpha(0f).translationY(dp(a, 8)).setDuration(180)
                    .withEndAction(() -> {
                        if (t.getParent() != null) ((ViewGroup) t.getParent()).removeView(t);
                    }).start();
        }, 1500);
    }

    /** 让一段可能抛错的动作不至于把 Activity 拖崩 */
    public static void guard(Activity a, Runnable r) {
        try {
            r.run();
        } catch (RuntimeException e) {
            android.util.Log.e("weavechat", "ui action failed", e);
            notice(a, "这个操作没成功：" + (e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage()));
        }
    }

    public static Drawable softTag(Context c, int color) {
        return Theme.panel(c, Theme.alpha(color, 0.16f), Theme.LINE, 8, 1.2f, 2f);
    }
}
