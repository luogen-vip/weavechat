package com.luogen.weavechat.ui3;

import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.luogen.weavechat.core.Account;
import com.luogen.weavechat.core.Core;
import com.luogen.weavechat.core.RoomInfo;
import com.luogen.weavechat.core.Session;
import com.luogen.weavechat.core.UserInfo;
import com.luogen.weavechat.proto.ChatBackend;

import java.util.List;

/** 发现：搜人私聊，或搜公开房间加入。 */
public class Discover3Pane extends ScrollView {

    public interface Host {
        void openPeer(String peerId, String name, String kind);

        void pickedUser(String userId, String name);
    }

    private final Core core;
    private final Account account;
    private final Host host;
    private final Ui.Seg seg;
    private final EditText input;
    private final LinearLayout results;
    private final TextView status;
    private int mode;
    private boolean searching;

    public Discover3Pane(Context c, Core core, Account account, Host host) {
        super(c);
        this.core = core;
        this.account = account;
        this.host = host;
        setFillViewport(true);
        setVerticalScrollBarEnabled(false);
        setClipToPadding(false);

        LinearLayout page = Ui.col(c);
        page.setPadding(Ui.dp(c, 18), Ui.dp(c, 4), Ui.dp(c, 18), Ui.dp(c, 90));
        addView(page, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView title = Ui.display(c, "发现");
        page.addView(title);
        TextView sub = Ui.text(c, "按 ID 找人，或者搜一个公开房间直接进去看看。", 13, Theme.SUB);
        sub.setPadding(0, Ui.dp(c, 8), 0, 0);
        page.addView(sub);

        page.addView(Ui.spacer(c, 20));

        seg = new Ui.Seg(c, "找人", "找房间");
        page.addView(seg, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(c, 40)));

        page.addView(Ui.spacer(c, 14));

        LinearLayout searchRow = Ui.row(c);
        LinearLayout box = Ui.row(c);
        box.setBackground(Theme.stroke(Theme.SURF, c, 18, Theme.LINE, 0.9f));
        box.setPadding(Ui.dp(c, 14), 0, Ui.dp(c, 6), 0);
        searchRow.addView(box, new LinearLayout.LayoutParams(0, Ui.dp(c, 46), 1f));
        box.addView(Ui.icon(c, Glyph.SEARCH, Theme.SUB, 16));
        input = new EditText(c);
        input.setHint("用户名或 @user:server");
        input.setSingleLine(true);
        input.setTextSize(14);
        input.setTextColor(Theme.INK);
        input.setHintTextColor(Theme.alpha(Theme.SUB, 0.7f));
        input.setBackground(null);
        input.setPadding(Ui.dp(c, 10), 0, Ui.dp(c, 8), 0);
        box.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        TextView go = Ui.pill(c, "搜索", true, this::doSearch);
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                Ui.dp(c, 34));
        glp.leftMargin = Ui.dp(c, 8);
        searchRow.addView(go, glp);
        page.addView(searchRow);

        page.addView(Ui.spacer(c, 10));
        status = Ui.text(c, "", 12, Theme.SUB);
        page.addView(status);

        page.addView(Ui.spacer(c, 6));
        results = Ui.col(c);
        page.addView(results);

        seg.onPick = () -> {
            mode = seg.index();
            input.setHint(mode == 0 ? "用户名或 @user:server" : "房间名、别名或地址");
            results.removeAllViews();
            hintForMode();
        };
        hintForMode();
    }

    public void mode(int i) {
        if (i < 0 || i > 1) return;
        seg.select(i);
        mode = i;
        input.setHint(mode == 0 ? "用户名或 @user:server" : "房间名、别名或地址");
        results.removeAllViews();
        hintForMode();
    }

    private void hintForMode() {
        if (results.getChildCount() > 0) return;
        status.setText(mode == 0 ? "输个 ID 试试，比如 luogen 或 @luogen:matrix.org"
                : "可以搜 #房间:服务器，也可以直接搜关键词");
        addTips();
    }

    /** 没结果时给一张「怎么写地址」的小抄，避免用户面对空白页 */
    private void addTips() {
        LinearLayout card = Ui.col(getContext());
        card.setBackground(Theme.stroke(Theme.SURF, getContext(), 18, Theme.LINE, 0.9f));
        card.setPadding(Ui.dp(getContext(), 16), Ui.dp(getContext(), 14),
                Ui.dp(getContext(), 16), Ui.dp(getContext(), 14));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = Ui.dp(getContext(), 16);
        results.addView(card, clp);

        TextView head = Ui.label(getContext(), "地址怎么写");
        card.addView(head);

        String[][] tips = {
                {"Matrix 用户", "@luogen:matrix.org"},
                {"Matrix 房间", "#开源社区:matrix.org"},
                {"XMPP 用户", "luogen@jabber.org"},
                {"XMPP 房间", "chat@conference.jabber.org"},
        };
        for (String[] t : tips) {
            LinearLayout row = Ui.row(getContext());
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = Ui.dp(getContext(), 9);
            card.addView(row, rlp);
            TextView k = Ui.text(getContext(), t[0], 12, Theme.SUB);
            row.addView(k, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView v = Ui.text(getContext(), t[1], 12, Theme.INK);
            v.setTypeface(Typeface.MONOSPACE);
            row.addView(v);
        }
        TextView foot = Ui.text(getContext(), "不知道地址也没关系，直接输入关键词，我来搜。", 11.5f,
                Theme.alpha(Theme.SUB, 0.9f));
        foot.setPadding(0, Ui.dp(getContext(), 12), 0, 0);
        card.addView(foot);
    }

    private void doSearch() {
        if (searching) return;
        String q = input.getText().toString().trim();
        if (q.isEmpty()) {
            status.setText("先输入要搜的内容");
            return;
        }
        searching = true;
        status.setText("正在搜…");
        results.removeAllViews();
        ChatBackend b;
        try {
            b = core.ensureBackend(account);
        } catch (RuntimeException e) {
            searching = false;
            status.setText("连接还没准备好：" + e.getMessage());
            return;
        }
        if (mode == 0) {
            b.searchUsers(q, new ChatBackend.Callback<List<UserInfo>>() {
                @Override
                public void onOk(List<UserInfo> value) {
                    post(() -> renderUsers(value));
                }

                @Override
                public void onErr(String message) {
                    post(() -> {
                        searching = false;
                        status.setText("没搜到：" + message);
                    });
                }
            });
        } else {
            b.searchPublicRooms(q, new ChatBackend.Callback<List<RoomInfo>>() {
                @Override
                public void onOk(List<RoomInfo> value) {
                    post(() -> renderRooms(value, q));
                }

                @Override
                public void onErr(String message) {
                    post(() -> {
                        searching = false;
                        status.setText("没搜到：" + message);
                    });
                }
            });
        }
    }

    private void renderUsers(List<UserInfo> list) {
        searching = false;
        results.removeAllViews();
        if (list == null || list.isEmpty()) {
            status.setText("没有匹配的人。可以换个关键词，或者直接输完整 ID 私聊。");
            if (input.getText().length() > 0) {
                addDirect(input.getText().toString().trim());
            }
            return;
        }
        status.setText(list.size() + " 个结果");
        for (UserInfo u : list) {
            addRow(u.avatar, u.name == null || u.name.isEmpty() ? u.id : u.name, u.id,
                    "私聊", false, () -> host.pickedUser(u.id, u.name));
        }
    }

    private void addDirect(String id) {
        addRow("", "直接和 " + id + " 开始", "如果这个 ID 存在，就能建立会话", "私聊", true,
                () -> host.pickedUser(id, id));
    }

    private void renderRooms(List<RoomInfo> list, String query) {
        searching = false;
        results.removeAllViews();
        if (list == null || list.isEmpty()) {
            status.setText("没搜到公开房间。也可以直接输入房间地址加入。");
            if (query.startsWith("#") || query.startsWith("!")) {
                addJoin(query, query, "按地址加入");
            }
            return;
        }
        status.setText(list.size() + " 个房间");
        for (RoomInfo r : list) {
            String sub = (r.topic == null || r.topic.isEmpty() ? r.id : r.topic)
                    + (r.members > 0 ? " · " + r.members + " 人" : "");
            addRow(r.avatar, r.name == null || r.name.isEmpty() ? r.id : r.name, sub,
                    r.joined ? "进入" : "加入", r.joined, () -> join(r));
        }
    }

    private void addJoin(String id, String name, String sub) {
        RoomInfo r = new RoomInfo();
        r.id = id;
        r.name = name;
        addRow("", name, sub, "加入", true, () -> join(r));
    }

    private void join(RoomInfo r) {
        status.setText("正在进入 " + (r.name == null ? r.id : r.name) + "…");
        ChatBackend backend;
        try {
            backend = core.ensureBackend(account);
        } catch (RuntimeException e) {
            status.setText("还没连上：" + e.getMessage());
            return;
        }
        backend.joinRoom(r.id, new ChatBackend.Callback<String>() {
            @Override
            public void onOk(String value) {
                String peer = value == null || value.isEmpty() ? r.id : value;
                Session s = core.ensureSession(account.id, peer,
                        r.name == null || r.name.isEmpty() ? peer : r.name, "group");
                s.joined = true;
                core.db.upsertSession(s);
                post(() -> host.openPeer(peer, s.name, "group"));
            }

            @Override
            public void onErr(String message) {
                post(() -> status.setText("进不去：" + message));
            }
        });
    }

    private void addRow(String avatar, String title, String sub, String action, boolean filled, Runnable run) {
        LinearLayout row = Ui.row(getContext());
        row.setPadding(Ui.dp(getContext(), 4), Ui.dp(getContext(), 12), Ui.dp(getContext(), 4),
                Ui.dp(getContext(), 12));
        Ui.Avatar av = new Ui.Avatar(getContext());
        av.set(title);
        av.group(title.startsWith("#") || title.startsWith("!"));
        row.addView(av, new LinearLayout.LayoutParams(Ui.dp(getContext(), 44), Ui.dp(getContext(), 44)));
        LinearLayout mid = Ui.col(getContext());
        LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        mlp.leftMargin = Ui.dp(getContext(), 12);
        row.addView(mid, mlp);
        TextView t = Ui.title(getContext(), title, 14.5f, Theme.INK);
        t.setSingleLine(true);
        t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        mid.addView(t);
        TextView s = Ui.text(getContext(), sub, 11.5f, Theme.SUB);
        s.setSingleLine(true);
        s.setEllipsize(android.text.TextUtils.TruncateAt.END);
        s.setPadding(0, Ui.dp(getContext(), 3), 0, 0);
        mid.addView(s);
        row.addView(Ui.pill(getContext(), action, filled, run));
        results.addView(row);
        results.addView(Ui.hair(getContext()));
    }
}
