package com.luogen.weavechat.ui4;

import android.app.Activity;
import android.content.Context;
import android.Manifest;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.luogen.weavechat.core.Account;
import com.luogen.weavechat.core.Core;
import com.luogen.weavechat.core.Session;
import com.luogen.weavechat.proto.Addr;
import com.luogen.weavechat.proto.ChatBackend;
import com.luogen.weavechat.util.Fmt;
import com.luogen.weavechat.util.ImageCache;
import com.luogen.weavechat.util.Perf;

import java.util.ArrayList;
import java.util.List;

/** 主界面：会话列表 / 发现 / 我。三页共用一套外壳，切换不销毁 Activity。 */
public class InboxActivity extends Activity implements Core.Listener,
        DiscoverPane.Host, ProfilePane.Host {

    public static final String EXTRA_TAB = "tab";

    private Core core;
    private Account account;

    private FrameLayout root;
    private LinearLayout page;
    private LinearLayout content;
    private Tabs tabs;
    private LinearLayout headTop, titleRow;
    private LinearLayout.LayoutParams titleLp;
    private View fab;
    private RecyclerView list;
    private Adapter adapter;
    private LinearLayout searchBar;
    private EditText searchEdit;
    private TextView nameView, statusView, titleView, countView;
    private LinearLayout emptyView;
    private Ui.Avatar avatar;
    private int tab;
    private String filter = "";
    private DiscoverPane discover;
    private ProfilePane profile;
    private boolean listening;
    private final java.util.Set<String> avatarTried = new java.util.HashSet<>();
    private final android.os.Handler listHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable refreshRunnable = () -> {
        if (!isFinishing()) refreshList();
    };

    @Override
    protected void onCreate(Bundle b) {
        long __t = android.os.SystemClock.uptimeMillis();
        super.onCreate(b);
        Perf.mark("收件箱.super", android.os.SystemClock.uptimeMillis() - __t);
        overridePendingTransition(0, 0);
        Theme.load(this);
        Theme.window(this);
        Perf.mark("收件箱.主题", android.os.SystemClock.uptimeMillis() - __t);
        core = Core.get(this);
        account = core.accounts.current();
        if (account == null) {
            startActivity(new Intent(this, SignInActivity.class));
            finish();
            return;
        }
        setContentView(build());
        Perf.mark("收件箱.建视图", android.os.SystemClock.uptimeMillis() - __t);
        askNotificationPermission();
        Perf.mark("收件箱.权限", android.os.SystemClock.uptimeMillis() - __t);
        core.addListener(this);
        listening = true;
        if (!core.ensureBackend(account).isConnected()) core.connect(account);
        refreshHeader();
        Perf.mark("收件箱.头像", android.os.SystemClock.uptimeMillis() - __t);
        refreshList();
        int start = b != null ? b.getInt("tab", 0) : getIntent().getIntExtra(EXTRA_TAB, 0);
        if (start != 0) switchTab(start);
        Perf.mark("收件箱创建", android.os.SystemClock.uptimeMillis() - __t);
        // 首屏画完后再预建另外两页，等用户点页签时不用在主线程现建
        root.postDelayed(this::prebuildPanes, 1200);
    }

    private void prebuildPanes() {
        if (isFinishing() || account == null) return;
        if (discover == null) discover = new DiscoverPane(this, core, account, this);
        if (profile == null) profile = new ProfilePane(this, core, account, this);
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
    }

    /** 发现页：给当前账号加一个别的协议的账号 */
    @Override
    public void addAccount(String protocol) {
        Intent i = new Intent(this, SignInActivity.class);
        i.putExtra("add", true);
        i.putExtra("protocol", protocol);
        startActivity(i);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (account != null) {
            refreshHeader();
            refreshList();
        }
        int t = intent.getIntExtra(EXTRA_TAB, -1);
        if (t >= 0 && t <= 2) switchTab(t);
    }

    // ---------------- 结构 ----------------

    private View build() {
        root = new FrameLayout(this);
        root.setBackground(Theme.canvas());

        page = Ui.col(this);
        root.addView(page, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        page.addView(buildHeader());
        page.addView(buildSearch());

        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        page.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        list = new RecyclerView(this);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setClipToPadding(false);
        list.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 96));
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        adapter = new Adapter();
        list.setAdapter(adapter);
        content.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        tabs = new Tabs(this);
        tabs.onPick = this::switchTab;
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.leftMargin = Ui.dp(this, 10);
        tlp.rightMargin = Ui.dp(this, 10);
        tlp.bottomMargin = Ui.dp(this, 10);
        page.addView(tabs, tlp);

        fab = buildFab();
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 56));
        flp.gravity = Gravity.BOTTOM | Gravity.END;
        flp.rightMargin = Ui.dp(this, 18);
        flp.bottomMargin = Ui.dp(this, 84);
        root.addView(fab, flp);
        Ui.insets(root);
        return root;
    }

    private View buildHeader() {
        LinearLayout head = Ui.col(this);
        head.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 0));

        LinearLayout top = Ui.row(this);
        headTop = top;
        head.addView(top);

        avatar = new Ui.Avatar(this);
        top.addView(avatar, new LinearLayout.LayoutParams(Ui.dp(this, 34), Ui.dp(this, 34)));
        Ui.tap(avatar, this::accountMenu);

        LinearLayout who = Ui.col(this);
        LinearLayout.LayoutParams wlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        wlp.leftMargin = Ui.dp(this, 10);
        top.addView(who, wlp);
        nameView = Ui.title(this, "", 14, Theme.INK);
        nameView.setTypeface(Theme.BLACK);
        who.addView(nameView);
        statusView = Ui.mono(this, "", 9.5f, Theme.SUB);
        statusView.setPadding(0, Ui.dp(this, 3), 0, 0);
        statusView.setSingleLine(true);
        who.addView(statusView);

        top.addView(Ui.iconButton(this, Glyph.SEARCH, Theme.SUB, this::toggleSearch));
        top.addView(Ui.iconButton(this, Glyph.MORE, Theme.SUB, this::mainMenu));

        LinearLayout titleRow = Ui.row(this);
        this.titleRow = titleRow;
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.topMargin = Ui.dp(this, 14);
        titleLp = tlp;
        head.addView(titleRow, tlp);
        titleView = Ui.display(this, "消息");
        titleRow.addView(titleView);
        countView = Ui.title(this, "", 10, Theme.BG);
        countView.setTypeface(Theme.BLACK);
        countView.setGravity(Gravity.CENTER);
        countView.setBackground(Theme.panel(this, Theme.INK, Theme.INK, 6, 1.2f, 0f));
        countView.setPadding(Ui.dp(this, 7), Ui.dp(this, 3), Ui.dp(this, 7), Ui.dp(this, 3));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.leftMargin = Ui.dp(this, 10);
        clp.topMargin = Ui.dp(this, 6);
        titleRow.addView(countView, clp);
        head.addView(Ui.spacer(this, 10));
        return head;
    }

    private View buildSearch() {
        searchBar = Ui.row(this);
        searchBar.setVisibility(View.GONE);
        searchBar.setPadding(Ui.dp(this, 18), Ui.dp(this, 4), Ui.dp(this, 14), Ui.dp(this, 10));
        LinearLayout box = Ui.row(this);
        box.setBackground(Theme.panel(this, Theme.SURF, Theme.LINE, 13, 1.5f, 3f));
        box.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 6), 0);
        searchBar.addView(box, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 44)));
        box.addView(Ui.icon(this, Glyph.SEARCH, Theme.SUB, 16));
        searchEdit = new EditText(this);
        searchEdit.setHint("搜会话名、内容或地址");
        searchEdit.setSingleLine(true);
        searchEdit.setTextSize(14);
        searchEdit.setTextColor(Theme.INK);
        searchEdit.setHintTextColor(Theme.alpha(Theme.SUB, 0.7f));
        searchEdit.setBackground(null);
        searchEdit.setPadding(Ui.dp(this, 10), 0, Ui.dp(this, 8), 0);
        box.addView(searchEdit, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        box.addView(Ui.iconButton(this, Glyph.CLOSE, Theme.SUB, this::toggleSearch));
        searchEdit.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void afterTextChanged(Editable e) {
                filter = e.toString().trim().toLowerCase();
                refreshList();
            }
        });
        return searchBar;
    }

    private View buildFab() {
        FrameLayout f = new FrameLayout(this);
        f.setBackground(Theme.panel(this, Theme.ACCENT, Theme.LINE, 16, 1.6f, 4f));
        IconView ic = new IconView(this);
        ic.glyph(Glyph.PLUS).color(Theme.ON_ACCENT).stroke(2.8f);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22));
        lp.gravity = Gravity.CENTER;
        f.addView(ic, lp);
        Ui.tap(f, this::newChatMenu);
        return f;
    }

    // ---------------- 列表 ----------------

    /** 切换 / 退出后统一换掉当前账号，旧页签和旧账号数据一起丢掉，避免“点了没反应”。 */
    private void askNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return;
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return;
        requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 9101);
    }

    private void applyAccount(Account next) {
        if (isFinishing()) return;
        if (next == null) {
            startActivity(new Intent(this, SignInActivity.class));
            finish();
            return;
        }
        if (account != null && account.id.equals(next.id)) {
            account = next;
            return;
        }
        // 切号不靠手工刷新几个控件：整页重建，列表/标题/头像/页签全部从新账号重新取，
        // 避免出现“标记换了、数据没换”的半切换状态。
        account = next;
        recreate();
    }

    private void refreshHeader() {
        if (account == null) return;
        avatar.set(account.shortName()).dot(false).online(core.stateOf(account.id) == Core.ST_ONLINE);
        String au = account.avatarUrl;
        int px = Ui.dp(this, 34);
        if (TextUtils.isEmpty(au)) {
            avatar.bitmap(null);
        } else {
            android.graphics.Bitmap hit = ImageCache.get(this).peek(au);
            if (hit != null) {
                // Avatar 自己会裁圆+缩放，别再在 UI 线程 createBitmap 裁一次
                avatar.bitmap(hit);
            } else {
                avatar.bitmap(null);
                final String key = "acct|" + au;
                avatar.setTag(key);
                ImageCache.get(this).load(account.id, au, bmp -> {
                    if (bmp != null && key.equals(avatar.getTag())) avatar.bitmap(bmp);
                });
            }
        }
        nameView.setText(account.shortName());
        statusView.setText(statusText());
    }

    private String statusText() {
        int st = core.stateOf(account.id);
        String conn = st == Core.ST_ONLINE ? "在线" : st == Core.ST_CONNECTING ? "连接中"
                : st == Core.ST_ERROR ? "连接出错" : "离线";
        return conn + " · " + (account.isMatrix() ? "Matrix" : "XMPP") + " · " + account.host();
    }

    private void refreshList() {
        long __t = android.os.SystemClock.uptimeMillis();
        if (account == null || adapter == null) return;
        List<Session> all = core.db.sessions(account.id);
        List<Session> out = new ArrayList<>();
        int unread = 0;
        for (Session s : all) {
            unread += Math.max(0, s.unread);
            if (filter.isEmpty()) {
                out.add(s);
            } else {
                String hay = ((s.name == null ? "" : s.name) + " " + (s.lastText == null ? "" : s.lastText)
                        + " " + s.peerId).toLowerCase();
                if (hay.contains(filter)) out.add(s);
            }
        }
        adapter.set(out);
        countView.setText(unread > 0 ? unread + " 条未读" : (all.isEmpty() ? "" : all.size() + " 个会话"));
        boolean empty = out.isEmpty();
        list.setVisibility(empty ? View.GONE : View.VISIBLE);
        Perf.mark("列表刷新", android.os.SystemClock.uptimeMillis() - __t);
        if (empty) showEmpty(filter.isEmpty()
                ? new String[]{"还没有会话", "右上角搜人，或者点右下角发起第一个对话"}
                : new String[]{"没找到", "换个关键词试试"});
    }

    private void showEmpty(String[] texts) {
        if (emptyView == null) {
            LinearLayout box = Ui.col(this);
            box.setGravity(Gravity.CENTER);
            box.setPadding(0, Ui.dp(this, 60), 0, 0);
            LinearLayout badge = new LinearLayout(this);
            badge.setGravity(Gravity.CENTER);
            badge.setBackground(Theme.panel(this, Theme.SURF, Theme.LINE, 13, 1.4f, 2.5f));
            badge.addView(Ui.icon(this, Glyph.INBOX, Theme.ACCENT, 26));
            box.addView(badge, new LinearLayout.LayoutParams(Ui.dp(this, 72), Ui.dp(this, 72)));
            TextView t = Ui.title(this, "", 16, Theme.INK);
            t.setPadding(0, Ui.dp(this, 16), 0, 0);
            t.setGravity(Gravity.CENTER);
            box.addView(t);
            TextView s = Ui.text(this, "", 12.5f, Theme.SUB);
            s.setPadding(0, Ui.dp(this, 6), 0, 0);
            s.setGravity(Gravity.CENTER);
            box.addView(s);
            emptyView = box;
            content.addView(box, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        emptyView.setVisibility(View.VISIBLE);
        ((TextView) emptyView.getChildAt(1)).setText(texts[0]);
        ((TextView) emptyView.getChildAt(2)).setText(texts[1]);
    }

    private class Adapter extends RecyclerView.Adapter<H> {
        private final List<Session> data = new ArrayList<>();

        void set(List<Session> d) {
            data.clear();
            data.addAll(d);
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public H onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new H();
        }

        @Override
        public void onBindViewHolder(@NonNull H h, int pos) {
            if (pos < 0 || pos >= data.size()) return;
            h.bind(data.get(pos));
        }

        @Override
        public int getItemCount() {
            return data.size();
        }
    }

    private class H extends RecyclerView.ViewHolder {
        final LinearLayout box, row;
        final Ui.Avatar av;
        final TextView name, preview, time, badge;

        H() {
            super(buildRow(InboxActivity.this));
            box = (LinearLayout) itemView;
            row = (LinearLayout) box.getChildAt(0);
            av = (Ui.Avatar) row.getChildAt(0);
            LinearLayout mid = (LinearLayout) row.getChildAt(1);
            LinearLayout top = (LinearLayout) mid.getChildAt(0);
            name = (TextView) top.getChildAt(0);
            time = (TextView) top.getChildAt(1);
            LinearLayout bottom = (LinearLayout) mid.getChildAt(1);
            preview = (TextView) bottom.getChildAt(0);
            badge = (TextView) bottom.getChildAt(1);
        }

        private static View buildRow(InboxActivity host) {
            LinearLayout box = Ui.col(host);
            box.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT));
            LinearLayout row = Ui.row(host);
            row.setPadding(Ui.dp(host, 16), Ui.dp(host, 13),
                    Ui.dp(host, 16), Ui.dp(host, 13));
            box.addView(row);

            Ui.Avatar av = new Ui.Avatar(host);
            row.addView(av, new LinearLayout.LayoutParams(Ui.dp(host, 46),
                    Ui.dp(host, 46)));

            LinearLayout mid = Ui.col(host);
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            mlp.leftMargin = Ui.dp(host, 13);
            row.addView(mid, mlp);

            LinearLayout top = Ui.row(host);
            mid.addView(top);
            TextView n = Ui.title(host, "", 15, Theme.INK);
            n.setTypeface(Theme.BLACK);
            n.setSingleLine(true);
            n.setEllipsize(TextUtils.TruncateAt.END);
            top.addView(n, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView tm = Ui.mono(host, "", 10, Theme.SUB);
            tm.setSingleLine(true);
            tm.setPadding(Ui.dp(host, 8), 0, 0, 0);
            top.addView(tm);

            LinearLayout bottom = Ui.row(host);
            bottom.setPadding(0, Ui.dp(host, 5), 0, 0);
            mid.addView(bottom);
            TextView pv = Ui.text(host, "", 12.5f, Theme.SUB);
            pv.setSingleLine(true);
            pv.setEllipsize(TextUtils.TruncateAt.END);
            bottom.addView(pv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView bd = Ui.title(host, "", 10, Theme.BG);
            bd.setTypeface(Theme.BLACK);
            bd.setGravity(Gravity.CENTER);
            bd.setBackground(Theme.panel(host, Theme.INK, Theme.INK, 6, 1.2f, 0f));
            bd.setPadding(Ui.dp(host, 6), 0, Ui.dp(host, 6), 0);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                    Ui.dp(host, 20));
            blp.leftMargin = Ui.dp(host, 8);
            bd.setMinimumWidth(Ui.dp(host, 22));
            bottom.addView(bd, blp);

            View hair = Ui.hair(host);
            LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    Math.max(1, Ui.dp(host, 0.7f)));
            hp.leftMargin = Ui.dp(host, 75);
            box.addView(hair, hp);
            return box;
        }

        void bind(Session s) {
            String shown = TextUtils.isEmpty(s.name) ? s.peerId : s.name;
            av.set(shown);
            av.group(s.isGroup());
            final String key = s.peerId + "|" + (s.avatar == null ? "" : s.avatar);
            av.setTag(key);
            int px = Ui.dp(InboxActivity.this, 46);
            int rad = Ui.dp(InboxActivity.this, 12);
            if (!TextUtils.isEmpty(s.avatar)) {
                android.graphics.Bitmap hit = ImageCache.get(InboxActivity.this).peek(s.avatar);
                if (hit != null) {
                    av.bitmap(ImageCache.centerCrop(hit, px, px, rad));
                } else {
                    av.bitmap(null);
                    ImageCache.get(InboxActivity.this).load(account.id, s.avatar, bmp -> {
                        if (bmp == null || !key.equals(av.getTag())) return;
                        av.bitmap(ImageCache.centerCrop(bmp, px, px, rad));
                    });
                }
            } else {
                av.bitmap(null);
                ChatBackend b = account.isMatrix() ? core.backend(account.id) : null;
                if (b != null && avatarTried.add(s.peerId)) {
                    b.enrichSession(s, new ChatBackend.Callback<Session>() {
                        @Override
                        public void onOk(Session v) {
                            runOnUiThread(() -> {
                                if (!isFinishing()) refreshList();
                            });
                        }

                        @Override
                        public void onErr(String message) {
                        }
                    });
                }
            }
            av.online("online".equals(s.presence));
            av.dot(!s.isGroup() && s.unread > 0);
            name.setText(TextUtils.isEmpty(s.name) ? s.peerId : s.name);
            name.setTypeface(s.unread > 0 ? Theme.BLACK : Theme.BOLD);
            preview.setText(s.lastText == null ? "" : s.lastText);
            preview.setTextColor(s.unread > 0 ? Theme.INK : Theme.SUB);
            time.setText(s.lastTs == 0 ? "" : Fmt.listTime(s.lastTs));
            if (s.unread > 0) {
                badge.setVisibility(View.VISIBLE);
                badge.setText(s.unread > 99 ? "99+" : String.valueOf(s.unread));
            } else {
                badge.setVisibility(View.GONE);
            }
            Ui.press(row, () -> openChat(s.peerId, s.name, s.kind));
            row.setOnLongClickListener(v -> {
                sessionMenu(s);
                return true;
            });
        }
    }

    // ---------------- 导航 / 菜单 ----------------

    @Override
    public void openPeer(String peer, String name, String kind) {
        openChat(peer, name, kind);
    }

    public void openChat(String peer, String name, String kind) {
        Perf.start("进入会话");
        Intent i = new Intent(this, ThreadActivity.class);
        i.putExtra("account", account.id);
        i.putExtra("peer", peer);
        i.putExtra("name", name);
        i.putExtra("kind", kind);
        startActivity(i);
    }

    private void sessionMenu(Session s) {
        Sheet sh = Sheet.of(this).title(TextUtils.isEmpty(s.name) ? s.peerId : s.name)
                .note((s.isGroup() ? "群聊" : "私聊") + " · " + s.address());
        if (s.unread > 0) {
            sh.item(Glyph.CHECK, "标为已读", Theme.INK, () -> {
                core.db.clearUnread(account.id, s.peerId);
                refreshList();
            });
        }
        sh.item(Glyph.USERS, "查看资料", Theme.INK, () -> {
            Sheet d = Sheet.of(this).title(TextUtils.isEmpty(s.name) ? s.peerId : s.name);
            d.note("地址：" + s.address()
                    + "\n类型：" + (s.isGroup() ? "群聊" : "私聊")
                    + (s.presence == null || s.presence.isEmpty() ? "" : "\n状态：" + s.presence));
            d.cancelRow().show();
        });
        sh.item(Glyph.COPY, "复制地址", Theme.INK, () -> {
            android.content.ClipboardManager cm =
                    (android.content.ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("peer", s.address()));
            Ui.notice(this, "地址已复制");
        });
        sh.danger(Glyph.TRASH, "删除会话", () -> {
            core.db.deleteSession(account.id, s.peerId);
            refreshList();
        });
        sh.cancelRow().show();
    }

    private void mainMenu() {
        Sheet s = Sheet.of(this).title(account.shortName()).group("当前账号");
        s.item(Glyph.PLUS, "发起新对话", Theme.INK, this::newChatMenu);
        s.item(Glyph.SEARCH, "找人 / 找公开房间", Theme.INK, () -> switchTab(1));
        s.group("外观与设置");
        s.item(Theme.dark ? Glyph.SUN : Glyph.MOON, Theme.dark ? "换成纸白配色" : "换成石墨配色",
                Theme.INK, this::toggleTheme);
        s.item(Glyph.USERS, "账号与偏好", Theme.INK, () -> switchTab(2));
        s.item(Glyph.INFO, "这个协议能做什么", Theme.INK, () -> {
            Sheet d = Sheet.of(this).title(account.isMatrix() ? "Matrix 能力" : "XMPP 能力");
            d.note(core.ensureBackend(account).capabilityNote());
            d.cancelRow().show();
        });
        s.danger(Glyph.EXIT, "退出登录", this::logout);
        s.cancelRow().show();
    }

    private void newChatMenu() {
        if (tab != 0) switchTab(0);
        Sheet s = Sheet.of(this).title("开始一段新对话");
        s.note("可以直接按 ID 找人，也可以搜公开房间。");
        s.item(Glyph.AT, "找人私聊", Theme.INK, () -> {
            switchTab(1);
            switchDiscover(0);
        });
        s.item(Glyph.HASH, "找一个公开房间", Theme.INK, () -> {
            switchTab(1);
            switchDiscover(1);
        });
        s.item(Glyph.USERS, "看我的资料", Theme.INK, () -> switchTab(2));
        s.cancelRow().show();
    }

    private void accountMenu() {
        List<Account> all = core.accounts.accounts();
        Sheet s = Sheet.of(this).title("账号").group(all.size() + " 个已登录");
        for (Account a : all) {
            final Account acc = a;
            s.item(a.isMatrix() ? Glyph.AT : Glyph.HASH,
                    a.shortName() + (a.id.equals(account.id) ? "（当前）" : ""),
                    a.id.equals(account.id) ? Theme.ACCENT : Theme.INK, () -> switchAccount(acc));
        }
        s.item(Glyph.PLUS, "添加另一个账号", Theme.ACCENT, () -> {
            Intent i = new Intent(this, SignInActivity.class);
            i.putExtra("add", true);
            startActivity(i);
        });
        s.cancelRow().show();
    }

    private void switchAccount(Account a) {
        if (a.id.equals(account.id)) return;
        core.accounts.setCurrent(a.id);
        core.connect(a);
        applyAccount(a);
        Ui.notice(this, "已切到 " + a.shortName());
    }

    private void switchDiscover(int i) {
        if (discover != null) discover.mode(i);
    }

    private void toggleTheme() {
        Theme.save(this, !Theme.dark);
        recreate();
    }

    private void toggleSearch() {
        boolean show = searchBar.getVisibility() != View.VISIBLE;
        searchBar.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show) {
            searchEdit.requestFocus();
            searchEdit.postDelayed(() -> {
                android.view.inputmethod.InputMethodManager im =
                        (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
                if (im != null) im.showSoftInput(searchEdit, 0);
            }, 120);
        } else {
            searchEdit.setText("");
            filter = "";
            refreshList();
        }
    }

    private void switchTab(int i) {
        long __t = android.os.SystemClock.uptimeMillis();
        if (i < 0 || i > 2) i = 0;
        tab = i;
        tabs.select(i);
        boolean home = i == 0;
        if (headTop != null) headTop.setVisibility(home ? View.VISIBLE : View.GONE);
        if (titleRow != null) titleRow.setVisibility(home ? View.VISIBLE : View.GONE);
        content.removeAllViews();
        View v;
        if (i == 0) {
            v = list;
            fab.setVisibility(View.VISIBLE);
            titleView.setVisibility(View.VISIBLE);
            countView.setVisibility(View.VISIBLE);
            if (adapter.getItemCount() == 0) refreshList();
        } else if (i == 1) {
            if (discover == null) discover = new DiscoverPane(this, core, account, this);
            v = discover;
            fab.setVisibility(View.GONE);
            titleView.setVisibility(View.GONE);
            countView.setVisibility(View.GONE);
        } else {
            if (profile == null) profile = new ProfilePane(this, core, account, this);
            v = profile;
            fab.setVisibility(View.GONE);
            titleView.setVisibility(View.GONE);
            countView.setVisibility(View.GONE);
        }
        v.setAlpha(0f);
        v.setTranslationY(Ui.dp(this, 10));
        content.addView(v, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));
        v.animate().alpha(1f).translationY(0).setDuration(200).start();
        Perf.mark("页签切换", android.os.SystemClock.uptimeMillis() - __t);
    }

    private void logout() {
        Sheet.of(this).title("退出登录")
                .note("只清掉本机的登录状态，服务器上的消息不会动。")
                .danger(Glyph.EXIT, "退出 " + account.shortName(), () -> {
                    core.logout(account);
                    core.accounts.remove(account.id);
                    applyAccount(core.accounts.current());
                })
                .cancelRow().show();
    }

    // ---------------- Core 回调 ----------------

    @Override
    public void onSessionsChanged() {
        runOnUiThread(() -> {
            if (isFinishing()) return;
            listHandler.removeCallbacks(refreshRunnable);
            listHandler.postDelayed(refreshRunnable, 300);
        });
    }

    @Override
    public void onMessagesChanged(String accountId, String peerId) {
        if (account != null && account.id.equals(accountId)) {
            runOnUiThread(() -> {
                if (isFinishing()) return;
                listHandler.removeCallbacks(refreshRunnable);
                listHandler.postDelayed(refreshRunnable, 300);
            });
        }
    }

    @Override
    public void onConnectionChanged(String accountId, int state, String detail) {
        if (account != null && account.id.equals(accountId)) {
            runOnUiThread(() -> {
                if (!isFinishing()) refreshHeader();
            });
        }
    }

    @Override
    public void onTyping(String accountId, String peerId, boolean typing) {
    }

    // ---------------- 给两页用的回调 ----------------

    @Override
    public void pickedUser(String userId, String name) {
        String bad = Addr.problem(userId, account.isMatrix());
        if (Addr.of(userId) == Addr.UNKNOWN) {
            bad = "这不是一个完整地址，没法直接开聊。"
                    + (account.isMatrix() ? "Matrix 要写成 @名字:服务器。" : "XMPP 要写成 用户名@服务器。");
        }
        if (bad != null) {
            Ui.notice(this, bad);
            return;
        }
        Ui.notice(this, "正在和 " + (name == null ? userId : name) + " 建立会话…");
        core.ensureBackend(account).addContact(userId, new ChatBackend.Callback<String>() {
            @Override
            public void onOk(String value) {
                runOnUiThread(() -> openChat(value == null || value.isEmpty() ? userId : value,
                        name == null ? userId : name, "dm"));
            }

            @Override
            public void onErr(String message) {
                runOnUiThread(() -> Ui.notice(InboxActivity.this, "没打开：" + com.luogen.weavechat.util.Err.friendly(message)));
            }
        });
    }

    @Override
    public void onSwitched(Account a) {
        if (isFinishing()) return;
        // 切号必须整页重建：只改字段会出现“标签换了、会话还是上一个账号”的半切换。
        account = a;
        recreate();
    }

    @Override
    public void onLoggedOut() {
        if (isFinishing()) return;
        // 退出后重新读当前账号：有别的账号就自动登进去，没有就回登录页。
        recreate();
    }

    @Override
    public void recreateAll() {
        recreate();
    }

    @Override
    public Account current() {
        return account;
    }

    @Override
    public void openTab(int i) {
        switchTab(i);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 2001 && res == RESULT_OK && data != null && profile != null) {
            profile.onPicked(data.getData());
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        Perf.stop("返回收件箱");
        // 返回收件箱时绝不整页重建：重建会重新 build 全套视图，低端机上就是 2–3 秒黑屏。
        // 这里只把账号字段换成最新的，列表用现有视图刷新；真正切号仍走 onSwitched 的 recreate。
        Account cur = core.accounts.current();
        if (cur != null && account != null && !cur.id.equals(account.id)) {
            account = cur;
            refreshHeader();
            refreshList();
        }
    }

    @Override
    public void onBackPressed() {
        if (Sheet.closeTop(this)) return;
        if (tab != 0) {
            switchTab(0);
            return;
        }
        finish();
        overridePendingTransition(0, 0);
    }

    @Override
    protected void onDestroy() {
        if (listening) core.removeListener(this);
        super.onDestroy();
    }
    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(0, 0);
    }
}
