package com.luogen.weavechat.ui4;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.luogen.weavechat.service.LinkService;
import com.luogen.weavechat.core.Account;
import com.luogen.weavechat.core.Core;
import com.luogen.weavechat.proto.Addr;
import com.luogen.weavechat.proto.AuthDiscovery;
import com.luogen.weavechat.proto.AuthInfo;
import com.luogen.weavechat.proto.MatrixBackend;
import com.luogen.weavechat.proto.XmppBackend;
import com.luogen.weavechat.util.Err;

import java.util.ArrayList;
import java.util.List;

/** 登录 / 注册。默认 Matrix，可切到 XMPP；服务器可手填也可从预设里选。 */
public class SignInActivity extends Activity {

    private boolean xmpp;
    private boolean busy;
    private Ui.Field serverField, userField, passField;
    private TextView status, hint, cap;
    private LinearLayout loginBtn;
    private Ui.Seg seg;
    private AuthInfo auth;
    private String authFor = "";
    private boolean detecting;
    private LinearLayout chipsRow;
    private Runnable detectPending;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Theme.load(this);
        Theme.window(this);
        Core core = Core.get(this);
        boolean addMode = getIntent().getBooleanExtra("add", false);
        String proto = getIntent().getStringExtra("protocol");
        if (Account.P_XMPP.equals(proto)) xmpp = true;
        if (!addMode && core.accounts.current() != null) {
            goInbox();
            return;
        }
        setContentView(build());
    }

    private View build() {
        FrameLayout root = new FrameLayout(this);
        root.setBackground(Theme.canvas());

        // 角落大号编号水印
        TextView wm = new TextView(this);
        wm.setText("01");
        wm.setTextSize(132);
        wm.setTypeface(Theme.BLACK);
        wm.setTextColor(Theme.alpha(Theme.INK, 0.05f));
        wm.setIncludeFontPadding(false);
        FrameLayout.LayoutParams wlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        wlp.gravity = Gravity.TOP | Gravity.END;
        wlp.topMargin = Ui.dp(this, 46);
        wlp.rightMargin = Ui.dp(this, -10);
        root.addView(wm, wlp);

        ScrollView sc = new ScrollView(this);
        sc.setFillViewport(true);
        sc.setVerticalScrollBarEnabled(false);
        root.addView(sc, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        LinearLayout page = Ui.col(this);
        page.setPadding(Ui.dp(this, 24), Ui.dp(this, 14), Ui.dp(this, 24), Ui.dp(this, 32));
        sc.addView(page, new ScrollView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        // 品牌
        LinearLayout brand = Ui.row(this);
        Mark mk = new Mark(this);
        brand.addView(mk, new LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42)));
        LinearLayout bt = Ui.col(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        blp.leftMargin = Ui.dp(this, 12);
        brand.addView(bt, blp);
        TextView wordmark = Ui.title(this, "织语", 20, Theme.INK);
        wordmark.setTypeface(Theme.BLACK);
        wordmark.setLetterSpacing(0.12f);
        bt.addView(wordmark);
        TextView tag = Ui.mono(this, "WEAVECHAT 2.0", 9, Theme.SUB);
        tag.setLetterSpacing(0.18f);
        tag.setPadding(0, Ui.dp(this, 4), 0, 0);
        bt.addView(tag);
        page.addView(brand);

        page.addView(Ui.spacer(this, 30));

        LinearLayout kicker = Ui.row(this);
        kicker.setGravity(Gravity.CENTER_VERTICAL);
        TextView k = Ui.mono(this, "01", 10, Theme.BG);
        k.setTypeface(Theme.BLACK);
        k.setGravity(Gravity.CENTER);
        k.setBackground(Theme.panel(this, Theme.INK, Theme.INK, 5, 1.2f, 0f));
        k.setPadding(Ui.dp(this, 6), Ui.dp(this, 2), Ui.dp(this, 6), Ui.dp(this, 3));
        kicker.addView(k);
        TextView kt = Ui.mono(this, "连接账号", 10, Theme.SUB);
        kt.setLetterSpacing(0.2f);
        LinearLayout.LayoutParams klp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        klp.leftMargin = Ui.dp(this, 8);
        kicker.addView(kt, klp);
        page.addView(kicker);
        page.addView(Ui.spacer(this, 10));

        TextView h = Ui.display(this, "登录");
        h.setTextSize(36);
        page.addView(h);
        TextView sub = Ui.text(this, "一个客户端，两种开放协议。账号仍然留在你自己的服务器上。", 13, Theme.SUB);
        sub.setLineSpacing(Ui.dp(this, 3), 1f);
        sub.setPadding(0, Ui.dp(this, 8), 0, 0);
        page.addView(sub);

        page.addView(Ui.spacer(this, 24));

        LinearLayout card = Ui.card(this);
        card.setPadding(Ui.dp(this, 18), Ui.dp(this, 16), Ui.dp(this, 18), Ui.dp(this, 18));
        page.addView(card);

        // 协议
        seg = new Ui.Seg(this, "Matrix", "XMPP");
        seg.select(xmpp ? 1 : 0);
        seg.onPick = () -> {
            xmpp = seg.index() == 1;
            applyProtocol();
        };
        card.addView(seg, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 40)));

        card.addView(Ui.spacer(this, 18));

        // 服务器
        LinearLayout srvRow = Ui.row(this);
        serverField = Ui.field(this, "服务器", "matrix.org");
        srvRow.addView(serverField.box, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        srvRow.addView(Ui.iconButton(this, Glyph.CHEVRON, Theme.SUB, this::serverPresets));
        card.addView(srvRow);

        card.addView(Ui.spacer(this, 16));

        userField = Ui.field(this, "用户名", "luogen 或 @luogen:matrix.org");
        card.addView(userField.box);
        card.addView(Ui.spacer(this, 16));

        passField = Ui.field(this, "密码", "服务器密码");
        passField.password();
        card.addView(passField.box);

        status = Ui.text(this, "", 12, Theme.SUB);
        status.setPadding(0, Ui.dp(this, 12), 0, 0);
        status.setVisibility(View.GONE);
        card.addView(status);

        card.addView(Ui.spacer(this, 18));

        loginBtn = new LinearLayout(this);
        loginBtn.setGravity(Gravity.CENTER);
        loginBtn.setBackground(Theme.panel(this, Theme.ACCENT, Theme.LINE, 13, 1.6f, 4f));
        TextView lbl = Ui.title(this, "登录", 16, Theme.ON_ACCENT);
        lbl.setTypeface(Theme.BLACK);
        lbl.setLetterSpacing(0.06f);
        loginBtn.addView(lbl);
        card.addView(loginBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 52)));
        Ui.tap(loginBtn, this::doLogin);

        card.addView(Ui.spacer(this, 12));

        LinearLayout two = Ui.row(this);
        TextView reg = Ui.outline(this, "注册账号", this::doRegister);
        TextView web = Ui.outline(this, "网页登录 / 注册", () -> openWeb(true));
        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f);
        l1.rightMargin = Ui.dp(this, 6);
        LinearLayout.LayoutParams l2 = new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f);
        l2.leftMargin = Ui.dp(this, 6);
        two.addView(reg, l1);
        two.addView(web, l2);
        card.addView(two);

        page.addView(Ui.spacer(this, 10));
        cap = Ui.text(this, "", 11.5f, Theme.SUB);
        cap.setLineSpacing(Ui.dp(this, 3), 1f);
        page.addView(cap);

        page.addView(Ui.spacer(this, 14));

        hint = Ui.text(this, "", 12, Theme.SUB);
        hint.setLineSpacing(Ui.dp(this, 3.5f), 1f);
        page.addView(hint);

        page.addView(Ui.spacer(this, 20));

        // 常用服务器快捷键
        page.addView(Ui.label(this, "常用服务器"));
        page.addView(Ui.spacer(this, 8));
        chipsRow = Ui.row(this);
        chipsRow.setClipChildren(false);
        page.addView(chipsRow);
        refreshChips();

        page.addView(Ui.spacer(this, 26));
        TextView foot = Ui.text(this,
                "账号密码只存在本机，用 Android Keystore 加密；清后台、重启后会自动恢复登录。",
                11, Theme.alpha(Theme.SUB, 0.9f));
        foot.setLineSpacing(Ui.dp(this, 4), 1f);
        page.addView(foot);

        applyProtocol();
        serverField.edit.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void afterTextChanged(Editable e) {
                serverField.normal();
                if (status.getVisibility() == View.VISIBLE) status.setVisibility(View.GONE);
                final String v = e.toString().trim();
                if (detectPending != null) serverField.edit.removeCallbacks(detectPending);
                if (v.length() < 4 || !v.contains(".")) return;
                detectPending = SignInActivity.this::detect;
                serverField.edit.postDelayed(detectPending, 900);
            }
        });
        userField.edit.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void afterTextChanged(Editable e) {
                String v = e.toString().trim();
                int kind = Addr.of(v);
                if (kind == Addr.MATRIX && xmpp) {
                    xmpp = false;
                    seg.select(0);
                    applyProtocol();
                    Ui.notice(SignInActivity.this, "这是 Matrix ID，已切到 Matrix");
                } else if (kind == Addr.XMPP && !xmpp) {
                    xmpp = true;
                    seg.select(1);
                    applyProtocol();
                    Ui.notice(SignInActivity.this, "这是 XMPP 地址，已切到 XMPP");
                }
                if (v.startsWith("@") && v.contains(":")) {
                    int colon = v.indexOf(':');
                    String host = v.substring(colon + 1).trim();
                    String name = v.substring(1, colon);
                    serverField.setText(host);
                    userField.edit.setText(name);
                    userField.edit.setSelection(name.length());
                }
            }
        });
        Ui.insets(root);
        return root;
    }

    private void addChip(LinearLayout parent, String host) {
        TextView c = Ui.title(this, host, 12, Theme.SUB);
        c.setPadding(Ui.dp(this, 12), Ui.dp(this, 7), Ui.dp(this, 12), Ui.dp(this, 7));
        c.setBackground(Theme.panel(this, Theme.SURF, Theme.LINE, 10, 1.4f, 2.5f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Ui.dp(this, 8);
        parent.addView(c, lp);
        Ui.tap(c, () -> pickServer(host));
    }

    private List<String> recents() {
        String raw = getSharedPreferences("weavechat", MODE_PRIVATE)
                .getString("recent_" + key(), "");
        List<String> out = new ArrayList<>();
        for (String x : raw.split("\n")) {
            if (!x.trim().isEmpty() && !out.contains(x.trim())) out.add(x.trim());
        }
        return out;
    }

    private void remember(String host) {
        if (host == null) return;
        String h = host.trim();
        if (h.isEmpty() || Addr.isUrl(h)) {
            if (Addr.isUrl(h)) h = Addr.host(h);
            else return;
        }
        List<String> list = recents();
        list.remove(h);
        list.add(0, h);
        while (list.size() > 6) list.remove(list.size() - 1);
        StringBuilder sb = new StringBuilder();
        for (String x : list) sb.append(x).append('\n');
        getSharedPreferences("weavechat", MODE_PRIVATE).edit()
                .putString("recent_" + key(), sb.toString()).apply();
    }

    private void refreshChips() {
        if (chipsRow == null) return;
        chipsRow.removeAllViews();
        List<String> show = new ArrayList<>(recents());
        String[] defaults = xmpp
                ? new String[]{"jabber.org", "jabber.fr", "xmpp.jp"}
                : new String[]{"matrix.org", "mozilla.org", "envs.net"};
        for (String d : defaults) if (!show.contains(d)) show.add(d);
        while (show.size() > 3) show.remove(show.size() - 1);
        for (String h : show) addChip(chipsRow, h);
    }

    /** 服务器能力探测：弄清是密码登录还是网页登录，注册能不能在客户端做 */
    private void detect() {
        final String srv = serverField.value();
        if (srv.isEmpty()) {
            auth = null;
            authFor = "";
            if (cap != null) cap.setText("");
            return;
        }
        final String host = Addr.host(srv);
        final String key = key() + "|" + host;
        if (key.equals(authFor) && auth != null) {
            showAuth(auth);
            return;
        }
        if (detecting) return;
        detecting = true;
        cap.setTextColor(Theme.SUB);
        cap.setText("正在检测 " + host + " 的登录方式…");
        final boolean asXmpp = xmpp;
        new Thread(() -> {
            AuthInfo a = asXmpp ? AuthDiscovery.xmpp(host) : AuthDiscovery.matrix(host);
            boolean wrong = asXmpp && AuthDiscovery.looksMatrix(host);
            runOnUiThread(() -> {
                detecting = false;
                if (!key.equals(key() + "|" + Addr.host(serverField.value()))) return;
                auth = a;
                authFor = key;
                if (wrong) {
                    xmpp = false;
                    seg.select(0);
                    applyProtocol();
                    Ui.notice(this, "这台服务器是 Matrix 服务器，已切换到 Matrix");
                    detect();
                    return;
                }
                showAuth(a);
            });
        }).start();
    }

    private void showAuth(AuthInfo a) {
        if (cap == null) return;
        if (a == null) {
            cap.setText("");
            return;
        }
        if (!a.error.isEmpty()) {
            cap.setTextColor(Theme.DANGER);
            cap.setText(a.error);
            return;
        }
        cap.setTextColor(a.registerNeedsWeb && !a.webVerified ? Theme.DANGER : Theme.SUB);
        cap.setText("检测结果：" + a.note);
    }

    private interface Ready {
        void run();
    }

    /** 需要探测结果的按钮先等探测完，避免「不知道能不能网页登录就瞎跳」 */
    private void resolve(Ready next) {
        String srv = serverField.value();
        if (srv.isEmpty()) {
            next.run();
            return;
        }
        String host = Addr.host(srv);
        String key = key() + "|" + host;
        if (auth != null && key.equals(authFor)) {
            next.run();
            return;
        }
        status.setVisibility(View.VISIBLE);
        status.setTextColor(Theme.SUB);
        status.setText("先看一下这台服务器支持什么登录方式…");
        final boolean asXmpp = xmpp;
        new Thread(() -> {
            AuthInfo a = asXmpp ? AuthDiscovery.xmpp(host) : AuthDiscovery.matrix(host);
            runOnUiThread(() -> {
                auth = a;
                authFor = key;
                showAuth(a);
                status.setVisibility(View.GONE);
                next.run();
            });
        }).start();
    }

    private void applyProtocol() {
        serverField.edit.setHint(xmpp ? "jabber.org" : "matrix.org");
        userField.edit.setHint(xmpp ? "luogen" : "luogen 或 @luogen:matrix.org");
        hint.setText(xmpp
                ? "XMPP：填服务器域名即可，端口不是 5222 时写成 host:端口。XMPP 协议本身没有网页注册接口，账号要去服务器自己的网站注册。"
                : "Matrix：填域名就行，客户端会自动读取 .well-known 找到真正的 homeserver。用户名可以直接粘贴完整 ID。");
        String last = getSharedPreferences("weavechat", MODE_PRIVATE)
                .getString("last_server_" + key(), "");
        if (serverField.value().isEmpty() && !last.isEmpty()) serverField.setText(last);
        auth = null;
        authFor = "";
        if (cap != null) cap.setText("");
        refreshChips();
        if (!serverField.value().isEmpty()) detect();
    }

    private String key() {
        return xmpp ? "xmpp" : "matrix";
    }

    private void serverPresets() {
        Sheet s = Sheet.of(this).title(xmpp ? "常用 XMPP 服务器" : "常用 Matrix 服务器")
                .note("「用过」是你登录或注册过的服务器，点一下直接填进去。");
        List<String> used = recents();
        if (!used.isEmpty()) {
            s.note("用过");
            for (String h : used) s.item(Glyph.CHECK, h, Theme.INK, () -> pickServer(h));
        }
        s.note("预置");
        String[] list = xmpp
                ? new String[]{"jabber.org", "jabber.fr", "xmpp.jp", "conversations.im", "jabber.de", "404.city"}
                : new String[]{"matrix.org", "mozilla.org", "envs.net", "tchncs.de", "converser.eu"};
        for (String h : list) {
            if (used.contains(h)) continue;
            s.item(Glyph.HASH, h, Theme.INK, () -> pickServer(h));
        }
        s.cancelRow().show();
    }

    private void pickServer(String h) {
        serverField.setText(h);
        remember(h);
        refreshChips();
        detect();
    }

    private void busy(boolean b) {
        busy = b;
        loginBtn.setAlpha(b ? 0.55f : 1f);
        if (b) {
            status.setVisibility(View.VISIBLE);
            status.setTextColor(Theme.SUB);
            status.setText("正在连接服务器…");
        }
    }

    private void fail(String msg) {
        busy(false);
        status.setVisibility(View.VISIBLE);
        status.setTextColor(Theme.DANGER);
        status.setText(msg);
    }

    private String[] parse() {
        String srv = serverField.value();
        String user = userField.value();
        if (user.startsWith("@") && user.contains(":")) {
            int colon = user.indexOf(':');
            srv = user.substring(colon + 1).trim();
            user = user.substring(1, colon);
            serverField.setText(srv);
            userField.setText(user);
        } else if (user.contains("@") && srv.isEmpty()) {
            srv = user.substring(user.indexOf('@') + 1).trim();
            serverField.setText(srv);
        }
        if (srv.startsWith("@")) srv = srv.substring(1);
        return new String[]{srv, user, passField.edit.getText().toString()};
    }

    private void doLogin() {
        if (busy) return;
        String[] p = parse();
        final String srv = p[0], user = p[1], pass = p[2];
        if (srv.isEmpty()) {
            serverField.error();
            fail("还差服务器域名");
            return;
        }
        if (user.isEmpty()) {
            userField.error();
            fail("用户名要填一下");
            return;
        }
        String badName = xmpp ? xmppUserProblem(user) : null;
        if (badName != null) {
            userField.error();
            fail(badName);
            return;
        }
        if (pass.isEmpty() && xmpp) {
            passField.error();
            fail("密码要填一下");
            return;
        }
        getSharedPreferences("weavechat", MODE_PRIVATE).edit()
                .putString("last_server_" + key(), srv)
                .putString("last_user_" + key(), user).apply();
        if (pass.isEmpty()) {
            // Matrix 允许只走浏览器授权：没填密码先看服务器到底怎么说
            resolve(() -> {
                if (auth == null || (auth.sso && !auth.password)) {
                    startSso(srv);
                } else {
                    passField.error();
                    fail("密码要填一下");
                }
            });
            return;
        }
        resolve(() -> {
            if (!xmpp && auth != null && !auth.password) {
                if (auth.sso) startSso(srv);
                else offerWebLogin();
                return;
            }
            busy(true);
            new Thread(() -> {
                try {
                    Account a = xmpp ? XmppBackend.login(srv, user, pass) : MatrixBackend.login(srv, user, pass);
                    runOnUiThread(() -> done(a));
                } catch (Exception e) {
                    String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    runOnUiThread(() -> fail("登录没成功：" + Err.friendly(m)));
                }
            }).start();
        });
    }

    /** 走 MSC2965：浏览器授权 + 本地回环收授权码，登录结果能回到 App */
    private void startSso(String srv) {
        remember(srv);
        Intent i = new Intent(this, SsoActivity.class);
        i.putExtra("server", srv);
        if (auth != null) {
            i.putExtra("base", auth.baseUrl);
            i.putExtra("issuer", auth.issuer);
        }
        startActivity(i);
    }

    /** 这台服务器不收密码，只能浏览器授权：先说清楚再跳 */
    private void offerWebLogin() {
        String url = auth != null && auth.hasWebLogin() ? auth.loginUrl : "";
        boolean onlySso = auth != null && auth.sso && !auth.password;
        Sheet s = Sheet.of(this).title(onlySso ? "这台服务器只支持浏览器授权" : "这台服务器要网页登录");
        if (onlySso) {
            s.note("它的登录走 OAuth（MAS）。织语会用浏览器授权，登录完自动把登录凭证带回来，"
                    + "不需要手填密码。");
            s.item(Glyph.CHEVRON, "用浏览器登录（自动回到织语）", Theme.ACCENT, () -> startSso(serverField.value()));
        } else {
            s.note("它不接受客户端密码登录，必须在这台服务器自己的页面上登录。"
                    + (url.isEmpty() ? "" : "\n将要打开：" + url));
        }
        if (!url.isEmpty()) {
            s.item(Glyph.CHEVRON, "打开它的登录页", Theme.ACCENT, () -> open(url, false,
                    onlySso ? "这是它的网页登录页，登录后可以正常使用网页版" : "在网页上登录后，令牌会自动回到客户端"));
            if (onlySso) s.item(Glyph.COPY, "复制登录地址", Theme.INK, () -> copy(url));
        }
        s.cancelRow().show();
    }

    private void copy(String text) {
        if (text == null || text.isEmpty()) return;
        android.content.ClipboardManager cm =
                (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("url", text));
        Ui.notice(this, "已复制");
    }

    /** XMPP 的 localpart 只能是 ASCII；中文显示名直接拦下来，别丢给服务器报 Stringprep */
    private String xmppUserProblem(String user) {
        String local = user;
        int at = local.indexOf('@');
        if (at > 0) local = local.substring(0, at);
        if (local.matches("^[A-Za-z0-9!#$%&'*+/=?^_`{|}~.-]+$")) return null;
        return "XMPP 用户名只能用英文字母、数字和 . _ -，「" + local + "」是显示名，不能用来登录。";
    }

    private void doRegister() {
        String[] p = parse();
        final String srv = p[0], user = p[1], pass = p[2];
        if (srv.isEmpty()) {
            serverField.error();
            fail("先填服务器域名");
            return;
        }
        String badName = xmpp ? xmppUserProblem(user) : null;
        if (badName != null) {
            userField.error();
            fail(badName);
            return;
        }
        pendingSrv = srv;
        pendingUser = user;
        pendingPass = pass;
        pendingXmpp = xmpp;
        if (xmpp) {
            resolve(() -> {
                if (auth != null && auth.webVerified && auth.hasWebRegister()) {
                    offerWebRegister("XMPP 账号一般要在服务器网页注册，已找到它的页面");
                } else {
                    Ui.notice(this, "没找到这台服务器的网页注册地址，先按客户端注册试一次");
                    registerXmpp(srv, user, pass);
                }
            });
            return;
        }
        if (user.isEmpty() || pass.isEmpty()) {
            fail("客户端注册需要用户名和密码");
            return;
        }
        resolve(() -> {
            if (auth != null && !auth.registerClient && auth.registerNeedsWeb) {
                offerWebRegister("这台服务器不接受客户端注册");
                return;
            }
            registerMatrix(srv, user, pass);
        });
    }

    private void registerMatrix(String srv, String user, String pass) {
        busy(true);
        new Thread(() -> {
            try {
                Account a = MatrixBackend.register(srv, user, pass, null);
                runOnUiThread(() -> done(a));
            } catch (MatrixBackend.RegistrationNeedsWeb web) {
                runOnUiThread(() -> {
                    busy(false);
                    offerWebRegister("这台服务器要求网页注册（" + web.flows + "）");
                });
            } catch (Exception e) {
                String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                runOnUiThread(() -> {
                    busy(false);
                    fail("注册没成功：" + Err.friendly(m));
                    offerWebRegister("客户端注册没成功，可以改走网页注册");
                });
            }
        }).start();
    }

    private void registerXmpp(String srv, String user, String pass) {
        busy(true);
        new Thread(() -> {
            try {
                Account a = XmppBackend.register(srv, user, pass);
                runOnUiThread(() -> done(a));
            } catch (Exception e) {
                String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                runOnUiThread(() -> {
                    busy(false);
                    fail("注册没成功：" + Err.friendly(m));
                    offerWebRegister("这台服务器不允许客户端注册");
                });
            }
        }).start();
    }

    private String pendingSrv, pendingUser, pendingPass;
    private boolean pendingXmpp;

    private void offerWebRegister(String why) {
        String url = auth != null ? auth.registerUrl : "";
        boolean verified = auth != null && auth.webVerified;
        Sheet s = Sheet.of(this).title("去网页注册").note(why + "。");
        if (!url.isEmpty()) {
            String line = (verified ? "已确认是它的注册页：" : "这是它的服务器页面，注册入口可能在页面里：") + "\n" + url;
            s.note(line);
            s.item(Glyph.CHEVRON, "打开网页注册", Theme.ACCENT,
                    () -> open(url, true, verified ? "这是服务器自己的注册页，注册完会自动接回客户端" : "这是服务器页面，找到注册入口完成注册"));
            s.item(Glyph.COPY, "复制注册地址", Theme.INK, () -> copy(url));
        } else {
            s.note("没探测到它的网页注册地址。可以先打开服务器主页找「注册 / Sign up」，或者问服务器管理员要邀请。");
            s.item(Glyph.CHEVRON, "打开服务器主页", Theme.INK,
                    () -> open("https://" + Addr.host(serverField.value()), true, "这是服务器主页，注册入口可能在页面里"));
        }
        s.cancelRow().show();
    }

    private void openWeb(boolean register) {
        String srv = serverField.value();
        if (srv.isEmpty()) {
            serverField.error();
            fail("先填服务器域名");
            return;
        }
        resolve(() -> {
            if (xmpp) {
                if (auth != null && auth.hasWebRegister()) {
                    open(auth.registerUrl, true, auth.webVerified
                            ? "已打开这台服务器的注册页，注册完回来登录"
                            : "这是服务器页面，注册入口可能在页面里");
                } else {
                    open("https://" + Addr.host(srv), true, "没找到它的注册页，先打开服务器主页找入口");
                }
                return;
            }
            if (!register && auth != null && auth.sso && !auth.password) {
                startSso(srv);
                return;
            }
            String url = register ? (auth != null ? auth.registerUrl : "") : (auth != null ? auth.loginUrl : "");
            if (url == null || url.isEmpty()) {
                fail(register ? "没探测到这台服务器的网页注册地址" : "没探测到这台服务器的网页登录地址");
                return;
            }
            open(url, register, register ? "已打开这台服务器的注册页" : "已打开这台服务器的登录页，拿到令牌会自动回传");
        });
    }

    private void open(String url, boolean register, String tip) {
        remember(Addr.host(url));
        refreshChips();
        Ui.notice(this, tip);
        if (!xmpp && register) {
            // Element 的注册页要求现代浏览器，内置 WebView 会被判「不支持的浏览器」，交给系统浏览器
            try {
                Intent b = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
                startActivity(b);
                Ui.notice(this, "已用系统浏览器打开注册页；注册完回到织语，用「登录」走浏览器授权");
                return;
            } catch (Exception ignored) {
            }
        }
        Intent i = new Intent(this, WebActivity.class);
        i.putExtra("url", url);
        i.putExtra("protocol", xmpp ? Account.P_XMPP : Account.P_MATRIX);
        i.putExtra("server", serverField.value());
        i.putExtra("register", register);
        startActivityForResult(i, 1001);
    }

    private void done(Account a) {
        remember(a.server == null ? serverField.value() : a.server);
        Core core = Core.get(this);
        core.accounts.save(a);
        core.accounts.setCurrent(a.id);
        try {
            startForegroundService(new Intent(this, LinkService.class));
        } catch (Exception ignored) {
        }
        core.connect(a);
        busy(false);
        status.setVisibility(View.VISIBLE);
        status.setTextColor(Theme.ACCENT);
        status.setText("登录成功，正在进入…");
        new Handler(Looper.getMainLooper()).postDelayed(this::goInbox, 240);
    }

    private void goInbox() {
        if (isFinishing()) return;
        Intent i = new Intent(this, InboxActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(i);
        finish();
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == 1001 && res == RESULT_OK && data != null) {
            Account a = Core.get(this).accounts.get(data.getStringExtra("account_id"));
            if (a != null) done(a);
            else fail("网页登录没拿到令牌，可以改用密码登录");
        }
    }

    @Override
    public void onBackPressed() {
        if (Sheet.closeTop(this)) return;
        super.onBackPressed();
    }
}
