package com.luogen.weavechat.ui3;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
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

/** ui3 构件工厂：所有控件自绘，不套任何系统控件外观。 */
public class Ui {

    public static final Typeface MED = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    public static final Typeface REG = Typeface.create("sans-serif", Typeface.NORMAL);

    public static int dp(Context c, float v) {
        return Theme.dp(c, v);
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
        t.setTypeface(MED);
        return t;
    }

    /** 小节标签：全大写、加字距，用来分段落 */
    public static TextView label(Context c, String s) {
        TextView t = title(c, s, 10.5f, Theme.alpha(Theme.SUB, 0.95f));
        t.setLetterSpacing(0.18f);
        t.setAllCaps(true);
        return t;
    }

    /** 页面大标题 */
    public static TextView display(Context c, String s) {
        TextView t = title(c, s, 27, Theme.INK);
        t.setLetterSpacing(-0.01f);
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

    /** 通栏发丝线 */
    public static View hair(Context c) {
        return hair(c, 0);
    }

    public static View hair(Context c, float insetDp) {
        View v = new View(c);
        v.setBackgroundColor(Theme.LINE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Math.max(1, dp(c, 0.7f)));
        lp.leftMargin = dp(c, insetDp);
        v.setLayoutParams(lp);
        return v;
    }

    /** 圆角卡片容器 */
    public static LinearLayout card(Context c) {
        LinearLayout l = col(c);
        l.setBackground(Theme.card(c));
        l.setClipToOutline(false);
        return l;
    }

    // ---------------- 动效 ----------------

    /** 按下轻微下沉（0.97）+ 变淡，松开回弹；用于按钮、图标按钮 */
    public static void tap(View v, Runnable onClick) {
        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    view.animate().scaleX(0.97f).scaleY(0.97f).alpha(0.86f)
                            .setDuration(90).setInterpolator(new DecelerateInterpolator()).start();
                    break;
                case MotionEvent.ACTION_CANCEL:
                case MotionEvent.ACTION_UP:
                    view.animate().scaleX(1f).scaleY(1f).alpha(1f)
                            .setDuration(160).setInterpolator(new DecelerateInterpolator()).start();
                    break;
            }
            return false;
        });
        if (onClick != null) v.setOnClickListener(x -> runSafely(v, onClick));
    }

    /** 列表行：只换底色，不缩放，避免整行抖动 */
    public static void press(View v, Runnable onClick) {
        final Drawable origin = v.getBackground();
        final long[] downAt = {0L};
        v.setOnTouchListener((view, e) -> {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downAt[0] = System.currentTimeMillis();
                    view.setBackgroundColor(Theme.alpha(Theme.INK, 0.045f));
                    break;
                case MotionEvent.ACTION_CANCEL:
                    view.setBackground(origin);
                    break;
                case MotionEvent.ACTION_UP:
                    view.setBackground(origin);
                    // 长按已经弹了菜单，松手不要再顺带打开会话
                    if (System.currentTimeMillis() - downAt[0] < ViewConfiguration.getLongPressTimeout()) {
                        runSafely(view, onClick);
                    }
                    break;
            }
            return false;
        });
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
        box.addView(icon(c, g, color, 21));
        box.setLayoutParams(new LinearLayout.LayoutParams(dp(c, 44), dp(c, 44)));
        tap(box, onClick);
        return box;
    }

    /** 主按钮：实心主色胶囊，文字用主色上的反白 */
    public static TextView primary(Context c, String s, Runnable onClick) {
        TextView t = title(c, s, 15.5f, Theme.ON_ACCENT);
        t.setGravity(Gravity.CENTER);
        t.setLetterSpacing(0.02f);
        t.setBackground(Theme.solid(Theme.ACCENT, c));
        t.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 52)));
        tap(t, onClick);
        return t;
    }

    /** 次按钮：透明底 + 发丝描边 */
    public static TextView outline(Context c, String s, Runnable onClick) {
        TextView t = title(c, s, 15, Theme.INK);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Theme.stroke(0x00000000, c, 26, Theme.LINE, 1f));
        t.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(c, 50)));
        tap(t, onClick);
        return t;
    }

    /** 小胶囊按钮（列表右侧的“私聊/加入”） */
    public static TextView pill(Context c, String s, boolean filled, Runnable onClick) {
        TextView t = title(c, s, 12.5f, filled ? Theme.ON_ACCENT : Theme.ACCENT);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 14), 0, dp(c, 14), 0);
        t.setBackground(filled ? Theme.solid(Theme.ACCENT, c)
                : Theme.stroke(Theme.ACCENT_SOFT, c, 16, Theme.alpha(Theme.ACCENT, 0.35f), 1f));
        t.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(c, 30)));
        tap(t, onClick);
        return t;
    }

    /** 输入行：小标签 + 无框输入 + 底线 */
    public static class Field {
        public final LinearLayout box;
        public final EditText edit;
        private final View underline;
        private final Context c;

        Field(Context ctx, String label, String hint) {
            c = ctx;
            box = col(ctx);
            TextView lab = label(ctx, label);
            box.addView(lab);
            edit = new EditText(ctx);
            edit.setHint(hint);
            edit.setTextColor(Theme.INK);
            edit.setHintTextColor(Theme.alpha(Theme.SUB, 0.7f));
            edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            edit.setTypeface(REG);
            edit.setBackground(null);
            edit.setPadding(0, dp(ctx, 8), 0, dp(ctx, 9));
            edit.setSingleLine(true);
            edit.setInputType(InputType.TYPE_CLASS_TEXT);
            box.addView(edit);
            underline = new View(ctx);
            underline.setBackgroundColor(Theme.LINE);
            underline.setLayoutParams(new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.max(1, dp(ctx, 1))));
            box.addView(underline);
            edit.setOnFocusChangeListener((v, has) -> normal());
        }

        public String value() {
            return edit.getText().toString().trim();
        }

        public void setText(String s) {
            edit.setText(s);
        }

        public void error() {
            underline.setBackgroundColor(Theme.DANGER);
        }

        public void normal() {
            underline.setBackgroundColor(edit.hasFocus() ? Theme.ACCENT : Theme.LINE);
        }

        public Field password() {
            edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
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
            setPadding(dp(c, 18), dp(c, 14), dp(c, 14), dp(c, 14));
            LinearLayout mid = col(c);
            addView(mid, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            mid.addView(title(c, title, 15, Theme.INK));
            if (!TextUtils.isEmpty(sub)) {
                TextView s = text(c, sub, 11.5f, Theme.SUB);
                s.setPadding(0, dp(c, 3), 0, 0);
                mid.addView(s);
            }
            sw = new SwitchView(c);
            sw.checked = checked;
            addView(sw, new LinearLayout.LayoutParams(dp(c, 46), dp(c, 26)));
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

    public static class SwitchView extends View {
        public boolean checked;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint knob = new Paint(Paint.ANTI_ALIAS_FLAG);

        public SwitchView(Context c) {
            super(c);
            knob.setColor(0xFFFFFFFF);
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float r = h / 2f;
            fill.setColor(checked ? Theme.ACCENT : Theme.alpha(Theme.SUB, 0.35f));
            c.drawRoundRect(new RectF(0, 0, w, h), r, r, fill);
            float kr = r - Theme.dp(getContext(), 3);
            float cx = checked ? w - r : r;
            knob.setShadowLayer(Theme.dp(getContext(), 1.5f), 0, Theme.dp(getContext(), 0.7f), 0x33000000);
            c.drawCircle(cx, r, kr, knob);
        }
    }

    // ---------------- 分段控件 ----------------

    public static class Seg extends View {
        private final String[] items;
        private int index;
        private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint tx = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path clip = new Path();
        public Runnable onPick;

        public Seg(Context c, String... items) {
            super(c);
            this.items = items;
            tx.setTypeface(MED);
            tx.setTextAlign(Paint.Align.CENTER);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(Theme.dp(c, 1f));
        }

        public void select(int i) {
            index = i;
            invalidate();
        }

        public int index() {
            return index;
        }

        private float itemW() {
            return (getWidth() - Theme.dp(getContext(), 8)) / (float) items.length;
        }

        private float itemX(int i) {
            return Theme.dp(getContext(), 4) + i * itemW();
        }

        @Override
        protected void onDraw(Canvas c) {
            float h = getHeight(), w = getWidth();
            float rad = (h - Theme.dp(getContext(), 8)) / 2f;
            clip.reset();
            RectF outer = new RectF(0, 0, w, h);
            clip.addRoundRect(outer, rad + Theme.dp(getContext(), 4), rad + Theme.dp(getContext(), 4),
                    Path.Direction.CW);
            c.save();
            c.clipPath(clip);
            bg.setColor(Theme.dark ? Theme.SURF2 : Theme.SURF2);
            c.drawRect(0, 0, w, h, bg);

            float px = itemX(index);
            fill.setColor(Theme.SURF);
            fill.setShadowLayer(Theme.dp(getContext(), 3), 0, Theme.dp(getContext(), 1), 0x22000000);
            RectF pill = new RectF(px, Theme.dp(getContext(), 4), px + itemW(), h - Theme.dp(getContext(), 4));
            c.drawRoundRect(pill, rad, rad, fill);
            fill.clearShadowLayer();
            edge.setColor(Theme.LINE);
            c.drawRoundRect(pill, rad, rad, edge);
            c.restore();

            tx.setTextSize(Theme.dp(getContext(), 13.5f));
            for (int i = 0; i < items.length; i++) {
                tx.setColor(i == index ? Theme.INK : Theme.SUB);
                tx.setTypeface(i == index ? MED : REG);
                Paint.FontMetrics fm = tx.getFontMetrics();
                float by = h / 2f - (fm.ascent + fm.descent) / 2f;
                c.drawText(items[i], itemX(i) + itemW() / 2f, by, tx);
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_UP) {
                int i = (int) Math.floor((e.getX() - Theme.dp(getContext(), 4)) / itemW());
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

    public static class Avatar extends View {
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint txt = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint dotRing = new Paint(Paint.ANTI_ALIAS_FLAG);
        private String name = "";
        private boolean group;
        private boolean online;
        private boolean showDot;
        private android.graphics.Bitmap bmp;

        public Avatar(Context c) {
            super(c);
            txt.setTextAlign(Paint.Align.CENTER);
            txt.setTypeface(MED);
            dotRing.setColor(Theme.SURF);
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

        private int hueFor(String s) {
            int h = 0;
            for (int i = 0; i < s.length(); i++) h = h * 31 + s.charAt(i);
            return Math.abs(h) % 360;
        }

        @Override
        protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            float r = Math.min(w, h) / 2f;
            float cx = w / 2f, cy = h / 2f;
            if (bmp != null) {
                Path p = new Path();
                p.addCircle(cx, cy, r, Path.Direction.CW);
                c.save();
                c.clipPath(p);
                android.graphics.RectF dst = new android.graphics.RectF(cx - r, cy - r, cx + r, cy + r);
                c.drawBitmap(bmp, null, dst, new Paint(Paint.FILTER_BITMAP_FLAG));
                c.restore();
            } else {
                int hue = group ? 168 : hueFor(name);
                int c1 = android.graphics.Color.HSVToColor(new float[]{hue, Theme.dark ? 0.26f : 0.24f,
                        Theme.dark ? 0.55f : 0.90f});
                int c2 = android.graphics.Color.HSVToColor(new float[]{(hue + 22) % 360, Theme.dark ? 0.30f : 0.28f,
                        Theme.dark ? 0.40f : 0.78f});
                fill.setShader(new android.graphics.LinearGradient(0, 0, w, h, c1, c2,
                        android.graphics.Shader.TileMode.CLAMP));
                c.drawCircle(cx, cy, r, fill);
                fill.setShader(null);
                String s = group ? "#" : (name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase());
                txt.setColor(Theme.dark ? 0xFF10201B : 0xFF173029);
                txt.setTextSize(r * (group ? 0.9f : 0.8f));
                Paint.FontMetrics fm = txt.getFontMetrics();
                c.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2f, txt);
            }
            if (showDot && !group) {
                float dr = Math.max(r * 0.17f, Theme.dp(getContext(), 3.2f));
                float dx = cx + r * 0.66f, dy = cy + r * 0.66f;
                dotRing.setColor(Theme.BG);
                c.drawCircle(dx, dy, dr + Theme.dp(getContext(), 1.8f), dotRing);
                dot.setColor(online ? 0xFF35C08A : Theme.alpha(Theme.SUB, 0.55f));
                c.drawCircle(dx, dy, dr, dot);
            }
        }
    }

    // ---------------- 气泡 ----------------

    /** 手绘气泡：不对称圆角，靠发送方那一角收窄 */
    public static class BubbleBg extends android.graphics.drawable.Drawable {
        private final boolean out;
        private final float radiusPx;
        private final float smallPx;
        private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint edge = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();

        public BubbleBg(Context c, boolean outgoing, float radiusDp) {
            out = outgoing;
            radiusPx = Theme.dp(c, radiusDp);
            smallPx = Theme.dp(c, 7);
            fill.setColor(out ? Theme.OUT_BG : Theme.IN_BG);
            edge.setStyle(Paint.Style.STROKE);
            edge.setStrokeWidth(Math.max(1, Theme.dp(c, 0.8f)));
            edge.setColor(out ? Theme.OUT_LINE : Theme.IN_LINE);
        }

        @Override
        public void draw(Canvas c) {
            RectF r = new RectF(getBounds());
            float inset = edge.getStrokeWidth() / 2f;
            r.inset(inset, inset);
            float bl = out ? radiusPx : smallPx;
            float br = out ? smallPx : radiusPx;
            path.reset();
            path.addRoundRect(r, new float[]{
                    radiusPx, radiusPx,
                    radiusPx, radiusPx,
                    br, br,
                    bl, bl}, Path.Direction.CW);
            c.drawPath(path, fill);
            c.drawPath(path, edge);
        }

        @Override
        public void setAlpha(int alpha) {
            fill.setAlpha(alpha);
            edge.setAlpha(alpha);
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
        TextView t = text(a, msg, 13, Theme.dark ? Theme.INK : 0xFFF7F5EF);
        t.setGravity(Gravity.CENTER);
        t.setMaxLines(3);
        t.setPadding(dp(a, 18), dp(a, 11), dp(a, 18), dp(a, 11));
        t.setBackground(Theme.round(Theme.dark ? 0xF21B1E22 : 0xF2201F1D, a, 18));
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        lp.bottomMargin = dp(a, 92);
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

    public static GradientDrawable softTag(Context c, int color) {
        return Theme.stroke(Theme.alpha(color, 0.14f), c, 9, Theme.alpha(color, 0.22f), 0.8f);
    }
}
