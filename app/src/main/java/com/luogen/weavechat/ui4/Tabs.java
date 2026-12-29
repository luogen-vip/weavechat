package com.luogen.weavechat.ui4;

import android.content.Context;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 悬浮控制台：一整块贴纸浮在页面底部，选中的格子直接反白成墨块。 */
public class Tabs extends LinearLayout {

    public interface OnPick {
        void onPick(int index);
    }

    private final String[] labels = {"消息", "发现", "我"};
    private final Glyph[] icons = {Glyph.INBOX, Glyph.SEARCH, Glyph.USERS};
    private final LinearLayout[] cells = new LinearLayout[3];
    private final IconView[] iconViews = new IconView[3];
    private final TextView[] texts = new TextView[3];
    private int index;
    public OnPick onPick;

    public Tabs(Context c) {
        super(c);
        setOrientation(HORIZONTAL);
        setBackground(Theme.panel(c, Theme.SURF, Theme.LINE, 20, 1.6f, 4f));
        setPadding(Ui.dp(c, 6), Ui.dp(c, 6), Ui.dp(c, 6), Ui.dp(c, 6));
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            LinearLayout cell = new LinearLayout(c);
            cell.setOrientation(VERTICAL);
            cell.setGravity(Gravity.CENTER);
            cell.setPadding(Ui.dp(c, 6), Ui.dp(c, 7), Ui.dp(c, 6), Ui.dp(c, 6));

            IconView iv = new IconView(c);
            iv.glyph(icons[i]).stroke(2f);
            cell.addView(iv, new LinearLayout.LayoutParams(Ui.dp(c, 20), Ui.dp(c, 20)));

            TextView t = Ui.title(c, labels[i], 10, Theme.SUB);
            t.setGravity(Gravity.CENTER);
            t.setSingleLine(true);
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT);
            tlp.topMargin = Ui.dp(c, 3);
            cell.addView(t, tlp);

            cell.setOnClickListener(v -> select(idx, true));
            cells[i] = cell;
            iconViews[i] = iv;
            texts[i] = t;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            lp.setMargins(Ui.dp(c, 2), 0, Ui.dp(c, 2), 0);
            addView(cell, lp);
        }
        select(0, false);
    }

    public void select(int i) {
        select(i, false);
    }

    private void select(int i, boolean notify) {
        index = i;
        for (int k = 0; k < 3; k++) {
            boolean on = k == i;
            cells[k].setBackground(on
                    ? Theme.panel(getContext(), Theme.INK, Theme.INK, 14, 1.4f, 0f)
                    : null);
            iconViews[k].color(on ? Theme.BG : Theme.SUB);
            texts[k].setTextColor(on ? Theme.BG : Theme.SUB);
            texts[k].setTypeface(on ? Theme.BLACK : Ui.MED);
        }
        if (notify && onPick != null) onPick.onPick(i);
    }

    public int index() {
        return index;
    }
}
