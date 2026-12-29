package com.luogen.weavechat.ui3;

import android.app.Activity;
import android.content.Intent;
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
import com.luogen.weavechat.proto.MatrixBackend;
import com.luogen.weavechat.proto.XmppBackend;

/** 登录 / 注册。默认 Matrix，可切到 XMPP；服务器可手填也可从预设里选。 */
public class SignIn3Activity extends Activity {

    private boolean xmpp;
    private boolean busy;
    private Ui.Field serverField, userField, passField;
    private TextView status, hint;
    private LinearLayout loginBtn;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Theme.load(this);
        Theme.window(this);
        Core core = Core.get(this);
        boolean addMode = getIntent().getBooleanExtra("add", false);
        if (!addMode && core.accounts.current() != null) {
            goInbox();
            return;
        }
        setContentView(build());
    }

    private View build() {
        FrameLayout root = new FrameLayout(this);
        root.setBackground(Theme.canvas());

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
        brand.addView(mk, new LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)));
        LinearLayout bt = Ui.col(this);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        blp.leftMargin = Ui.dp(this, 12);
        brand.addView(bt, blp);
        bt.addView(Ui.title(this, "织语", 21, Theme.INK));
        TextView tag = Ui.label(this, "WeaveChat · Matrix / XMPP");
        tag.setPadding(0, Ui.dp(this, 4), 0, 0);
        bt.addView(tag);
        page.addView(brand);

        page.addView(Ui.spacer(this, 34));

        TextView h = Ui.display(this, "登录");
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
        Ui.Seg seg = new Ui.Seg(this, "Matrix", "XMPP");
        seg.select(0);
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
        loginBtn.setBackground(Theme.solid(Theme.ACCENT, this));
        TextView lbl = Ui.title(this, "登录", 15.5f, Theme.ON_ACCENT);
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

        page.addView(Ui.spacer(this, 18));

        hint = Ui.text(this, "", 12, Theme.SUB);
        hint.setLineSpacing(Ui.dp(this, 3.5f), 1f);
        page.addView(hint);

        page.addView(Ui.spacer(this, 20));

        // 常用服务器快捷键
        page.addView(Ui.label(this, "常用服务器"));
        page.addView(Ui.spacer(this, 8));
        LinearLayout chips = Ui.row(this);
        chips.setClipChildren(false);
        page.addView(chips);
        addChip(chips, "matrix.org");
        addChip(chips, "envs.net");
        addChip(chips, "jabber.org");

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
            }
        });
        userField.edit.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void onTextChanged(CharSequence s, int a, int b, int c) {
            }

            public void afterTextChanged(Editable e) {
                String v = e.toString().trim();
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
        c.setBackground(Theme.stroke(Theme.SURF, this, 14, Theme.LINE, 0.9f));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Ui.dp(this, 8);
        parent.addView(c, lp);
        Ui.tap(c, () -> {
            if (host.contains("jabber") || host.contains("xmpp")) {
                xmpp = true;
            }
            serverField.setText(host);
        });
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
    }

    private String key() {
        return xmpp ? "xmpp" : "matrix";
    }

    private void serverPresets() {
        String[] list = xmpp
                ? new String[]{"jabber.org", "xmpp.jp", "conversations.im", "jabber.de", "404.city"}
                : new String[]{"matrix.org", "envs.net", "tchncs.de", "converser.eu", "mozilla.org"};
        Sheet3 s = Sheet3.of(this).title(xmpp ? "常用 XMPP 服务器" : "常用 Matrix 服务器")
                .note("选一个填进去，也可以直接手打你自己的服务器地址。");
        for (String h : list) {
            s.item(Glyph.HASH, h, Theme.INK, () -> serverField.setText(h));
        }
        s.cancelRow().show();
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
        if (pass.isEmpty()) {
            passField.error();
            fail("密码要填一下");
            return;
        }
        busy(true);
        getSharedPreferences("weavechat", MODE_PRIVATE).edit()
                .putString("last_server_" + key(), srv)
                .putString("last_user_" + key(), user).apply();
        new Thread(() -> {
            try {
                Account a = xmpp ? XmppBackend.login(srv, user, pass) : MatrixBackend.login(srv, user, pass);
                runOnUiThread(() -> done(a));
            } catch (Exception e) {
                String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                runOnUiThread(() -> fail("登录没成功：" + m));
            }
        }).start();
    }

    private void doRegister() {
        String[] p = parse();
        final String srv = p[0], user = p[1], pass = p[2];
        if (srv.isEmpty()) {
            serverField.error();
            fail("先填服务器域名");
            return;
        }
        if (xmpp) {
            open(XmppBackend.webRegisterUrl(srv), true, "XMPP 账号需要在服务器网页注册，已打开对应页面");
            return;
        }
        if (user.isEmpty() || pass.isEmpty()) {
            fail("客户端注册需要用户名和密码");
            return;
        }
        busy(true);
        new Thread(() -> {
            try {
                Account a = MatrixBackend.register(srv, user, pass, null);
                runOnUiThread(() -> done(a));
            } catch (MatrixBackend.RegistrationNeedsWeb web) {
                runOnUiThread(() -> {
                    busy(false);
                    open(MatrixBackend.webAuthUrl(srv, true), true,
                            "这台服务器只接受网页注册（" + web.flows + "），已打开它自己的注册页");
                });
            } catch (Exception e) {
                String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                runOnUiThread(() -> {
                    busy(false);
                    open(MatrixBackend.webAuthUrl(srv, true), true,
                            "客户端注册没成功（" + m + "），改走该服务器的网页注册");
                });
            }
        }).start();
    }

    private void openWeb(boolean register) {
        String srv = serverField.value();
        if (srv.isEmpty()) {
            serverField.error();
            fail("先填服务器域名");
            return;
        }
        if (xmpp) {
            open(XmppBackend.webRegisterUrl(srv), true, "XMPP 账号请在这台服务器的网页上注册，完成后再回来登录");
            return;
        }
        open(MatrixBackend.webAuthUrl(srv, register), register,
                register ? "已打开这台服务器自己的注册页" : "已打开这台服务器自己的登录页，拿到令牌会自动回传");
    }

    private void open(String url, boolean register, String tip) {
        Ui.notice(this, tip);
        Intent i = new Intent(this, Web3Activity.class);
        i.putExtra("url", url);
        i.putExtra("protocol", xmpp ? Account.P_XMPP : Account.P_MATRIX);
        i.putExtra("server", serverField.value());
        i.putExtra("register", register);
        startActivityForResult(i, 1001);
    }

    private void done(Account a) {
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
        Intent i = new Intent(this, Inbox3Activity.class);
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
        if (Sheet3.closeTop(this)) return;
        super.onBackPressed();
    }
}
