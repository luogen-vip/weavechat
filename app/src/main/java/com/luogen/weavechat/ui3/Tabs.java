package com.luogen.weavechat.ui3;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 底部导航：图标落在淡色胶囊里，文字在下方；选中项整体换主色。 */
public class Tabs extends LinearLayout {

    public interface OnPick {
        void onPick(int index);
    }

    private final String[] labels = {"消息", "发现", "我"};
    private final Glyph[] icons = {Glyph.INBOX, Glyph.SEARCH, Glyph.USERS};
    private final LinearLayout[] cells = new LinearLayout[3];
    private final FrameLayout[] iconBoxes = new FrameLayout[3];
    private final IconView[] iconViews = new IconView[3];
    private final TextView[] texts = new TextView[3];
    private final Paint hair = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int index;
    public OnPick onPick;

    public Tabs(Context c) {
        super(c);
        setOrientation(HORIZONTAL);
        setBackgroundColor(Theme.SURF);
        setPadding(0, Ui.dp(c, 9), 0, Ui.dp(c, 9));
        hair.setColor(Theme.LINE);
        hair.setStyle(Paint.Style.STROKE);
        hair.setStrokeWidth(Math.max(1f, c.getResources().getDisplayMetrics().density * 0.6f));
        setWillNotDraw(false);

        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout cell = new LinearLayout(c);
            cell.setOrientation(VERTICAL);
            cell.setGravity(Gravity.CENTER);

            FrameLayout box = new FrameLayout(c);
            box.setPadding(Ui.dp(c, 13), Ui.dp(c, 5), Ui.dp(c, 13), Ui.dp(c, 5));
            IconView iv = new IconView(c);
            iv.glyph(icons[i]).stroke(1.7f);
            FrameLayout.LayoutParams ilp = new FrameLayout.LayoutParams(Ui.dp(c, 20), Ui.dp(c, 20));
            ilp.gravity = Gravity.CENTER;
            box.addView(iv, ilp);
            cell.addView(box, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));

            TextView t = Ui.title(c, labels[i], 10.5f, Theme.SUB);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = Ui.dp(c, 5);
            cell.addView(t, tlp);

            cell.setOnClickListener(v -> select(idx, true));
            cells[i] = cell;
            iconBoxes[i] = box;
            iconViews[i] = iv;
            texts[i] = t;
            addView(cell, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        }
        select(0, false);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawLine(0, hair.getStrokeWidth() / 2f, getWidth(), hair.getStrokeWidth() / 2f, hair);
    }

    public void select(int i) {
        select(i, false);
    }

    private void select(int i, boolean notify) {
        index = i;
        for (int k = 0; k < 3; k++) {
            boolean on = k == i;
            iconBoxes[k].setBackground(on ? Theme.round(Theme.ACCENT_SOFT, getContext(), 13) : null);
            iconViews[k].color(on ? Theme.ACCENT : Theme.alpha(Theme.SUB, 0.92f));
            texts[k].setTextColor(on ? Theme.ACCENT : Theme.SUB);
            texts[k].setTypeface(on ? Ui.MED : Ui.REG);
            texts[k].setAlpha(on ? 1f : 0.82f);
        }
    }

    public int index() {
        return index;
    }
}
