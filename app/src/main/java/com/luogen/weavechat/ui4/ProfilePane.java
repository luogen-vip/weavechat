package com.luogen.weavechat.ui4;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.luogen.weavechat.core.Account;
import com.luogen.weavechat.core.Core;
import com.luogen.weavechat.proto.ChatBackend;
import com.luogen.weavechat.proto.MatrixBackend;
import com.luogen.weavechat.util.ImageCache;
import com.luogen.weavechat.util.Perf;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.List;

/** 「我」：资料卡、偏好开关、账号管理、关于。 */
public class ProfilePane extends ScrollView {

    public interface Host {
        void onSwitched(Account a);

        void onLoggedOut();

        void recreateAll();

        Account current();

        void openTab(int i);
    }

    private final Core core;
    private Account account;
    private final Host host;
    private final LinearLayout page;
    private final Ui.Avatar big;
    private final TextView nameView, idView, protoView;

    public ProfilePane(Context c, Core core, Account account, Host host) {
        super(c);
        this.core = core;
        this.account = account;
        this.host = host;
        setFillViewport(true);
        setVerticalScrollBarEnabled(false);
        setClipToPadding(false);

        page = Ui.col(c);
        page.setPadding(Ui.dp(c, 18), Ui.dp(c, 4), Ui.dp(c, 18), Ui.dp(c, 96));
        addView(page, new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        page.addView(Ui.display(c, "我"));
        page.addView(Ui.spacer(c, 16));

        // 资料卡
        LinearLayout card = Ui.card(c);
        card.setPadding(Ui.dp(c, 18), Ui.dp(c, 18), Ui.dp(c, 18), Ui.dp(c, 16));
        page.addView(card);

        LinearLayout top = Ui.row(c);
        card.addView(top);
        big = new Ui.Avatar(c);
        top.addView(big, new LinearLayout.LayoutParams(Ui.dp(c, 62), Ui.dp(c, 62)));
        LinearLayout info = Ui.col(c);
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ilp.leftMargin = Ui.dp(c, 14);
        top.addView(info, ilp);
        nameView = Ui.title(c, "", 19, Theme.INK);
        info.addView(nameView);
        idView = Ui.text(c, "", 12, Theme.SUB);
        idView.setPadding(0, Ui.dp(c, 4), 0, 0);
        info.addView(idView);
        protoView = Ui.title(c, "", 10, Theme.ON_ACCENT);
        protoView.setLetterSpacing(0.12f);
        protoView.setGravity(Gravity.CENTER);
        protoView.setTypeface(Theme.BLACK);
        protoView.setBackground(Theme.panel(c, Theme.ACCENT, Theme.LINE, 5, 1.2f, 1.5f));
        protoView.setPadding(Ui.dp(c, 8), Ui.dp(c, 3), Ui.dp(c, 8), Ui.dp(c, 3));
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.topMargin = Ui.dp(c, 6);
        info.addView(protoView, plp);

        card.addView(Ui.spacer(c, 14));
        LinearLayout actions = Ui.row(c);
        card.addView(actions);
        TextView edit = Ui.outline(c, "编辑资料", this::editProfile);
        TextView copy = Ui.outline(c, "复制 ID", this::copyId);
        LinearLayout.LayoutParams a1 = new LinearLayout.LayoutParams(0, Ui.dp(c, 42), 1f);
        a1.rightMargin = Ui.dp(c, 5);
        LinearLayout.LayoutParams a2 = new LinearLayout.LayoutParams(0, Ui.dp(c, 42), 1f);
        a2.leftMargin = Ui.dp(c, 5);
        actions.addView(edit, a1);
        actions.addView(copy, a2);

        page.addView(Ui.spacer(c, 20));
        page.addView(Ui.label(c, "偏好"));
        page.addView(Ui.spacer(c, 8));

        LinearLayout prefs = Ui.card(c);
        page.addView(prefs);
        addSwitch(prefs, "深色界面", "纸白与石墨之间切换", Theme.dark, v -> {
            Theme.save(getContext(), v);
            host.recreateAll();
        });
        addSwitch(prefs, "新消息通知", "锁屏和通知栏提醒", core.accounts.notifyEnabled(), v ->
                core.accounts.setNotifyEnabled(v));
        addSwitch(prefs, "发送已读回执", "告诉对方你已经看过", core.accounts.sendReadReceipts(), v ->
                core.accounts.setSendReadReceipts(v));
        addSwitch(prefs, "共享输入状态", "让对方看到「正在输入」", core.accounts.sendTyping(), v ->
                core.accounts.setSendTyping(v));
        addSwitch(prefs, "回车即发送", "不按发送键，回车上屏直接发", core.accounts.sendOnEnter(), v ->
                core.accounts.setSendOnEnter(v));

        page.addView(Ui.spacer(c, 22));
        page.addView(Ui.label(c, "账号"));
        page.addView(Ui.spacer(c, 8));
        LinearLayout accounts = Ui.card(c);
        page.addView(accounts);
        rebuildAccounts(accounts);

        page.addView(Ui.spacer(c, 22));
        page.addView(Ui.label(c, "关于"));
        page.addView(Ui.spacer(c, 8));
        LinearLayout about = Ui.card(c);
        page.addView(about);
        row(about, Glyph.INFO, "协议能力", account.isMatrix() ? "Matrix" : "XMPP", () -> {
            Sheet d = Sheet.of((Activity) getContext()).title(account.isMatrix() ? "Matrix 能力" : "XMPP 能力");
            d.note(core.ensureBackend(account).capabilityNote());
            d.cancelRow().show();
        });
        if (account.isMatrix()) {
            row(about, Glyph.LOCK, "加密诊断", "本机密钥与最近错误", () -> {
                ChatBackend b = core.ensureBackend(account);
                if (b instanceof MatrixBackend) {
                    Sheet d = Sheet.of((Activity) getContext()).title("加密诊断");
                    d.note(((MatrixBackend) b).cryptoDiagnostics());
                    d.cancelRow().show();
                }
            });
            row(about, Glyph.INFO, "运行诊断", "点击/返回的实际耗时", () -> {
                Sheet d = Sheet.of((Activity) getContext()).title("运行诊断");
                d.note(Perf.report());
                d.cancelRow().show();
            });
            row(about, Glyph.LOCK, "设备验证", "接收其他客户端的验证申请", () -> {
                Intent i = new Intent(getContext(), VerifyActivity.class);
                i.putExtra("account", account.id);
                getContext().startActivity(i);
            });
        }
        row(about, Glyph.BELL, "后台保活", core.ignoringBattery() ? "已在允许名单里" : "允许后台常驻，消息才不漏", () -> {
            if (core.ignoringBattery()) {
                Ui.notice((Activity) getContext(), "已经在电池优化允许名单里，不需要再点");
                return;
            }
            core.requestIgnoreBattery();
            Ui.notice((Activity) getContext(), "已打开系统设置，请选择「允许」");
        });
        row(about, Glyph.LOCK, "版本", "2.1.5 · ui4", () -> {
            Sheet d = Sheet.of((Activity) getContext()).title("织语 2.1.5");
            d.note("Matrix 端到端加密走官方 Rust 加密核心（Olm/Megolm），XMPP 走 TLS。\n"
                    + "2.1.4 修掉 Matrix 同步里每个在线状态事件都全表扫会话、逐条写库、反复刷新的问题；去掉全部图标的软件层；"
                    + "复用头像和气泡的绘制对象，减少每帧分配；返回改为直接 finish，窗口底色与画布一致，不再黑一下。\n"
                    + "Matrix 设备验证在「我 → 设备验证」里接收和比对数字。");
            d.cancelRow().show();
        });

        refresh();
    }

    private void addSwitch(LinearLayout parent, String title, String sub, boolean def, Bool on) {
        Ui.SwitchRow r = new Ui.SwitchRow(getContext(), title, sub, def, null);
        r.onChange(on::set);
        parent.addView(r);
        parent.addView(Ui.hair(getContext(), 18));
    }

    private interface Bool {
        void set(boolean v);
    }

    private void row(LinearLayout parent, Glyph g, String title, String value, Runnable click) {
        LinearLayout r = Ui.row(getContext());
        r.setPadding(Ui.dp(getContext(), 18), Ui.dp(getContext(), 15), Ui.dp(getContext(), 18),
                Ui.dp(getContext(), 15));
        r.addView(Ui.icon(getContext(), g, Theme.SUB, 18));
        TextView t = Ui.title(getContext(), title, 14.5f, Theme.INK);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Ui.dp(getContext(), 12);
        r.addView(t, tlp);
        TextView v = Ui.text(getContext(), value, 12, Theme.SUB);
        r.addView(v);
        Ui.tap(r, click);
        parent.addView(r);
        parent.addView(Ui.hair(getContext(), 18));
    }

    private void rebuildAccounts(LinearLayout box) {
        box.removeAllViews();
        List<Account> all = core.accounts.accounts();
        for (Account a : all) {
            final Account acc = a;
            LinearLayout r = Ui.row(getContext());
            r.setPadding(Ui.dp(getContext(), 16), Ui.dp(getContext(), 12), Ui.dp(getContext(), 12),
                    Ui.dp(getContext(), 12));
            Ui.Avatar av = new Ui.Avatar(getContext());
            av.set(a.shortName());
            r.addView(av, new LinearLayout.LayoutParams(Ui.dp(getContext(), 38), Ui.dp(getContext(), 38)));
            loadAvatar(av, a);
            LinearLayout mid = Ui.col(getContext());
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            mlp.leftMargin = Ui.dp(getContext(), 12);
            r.addView(mid, mlp);
            mid.addView(Ui.title(getContext(), a.shortName() + (a.id.equals(account.id) ? " · 当前" : ""),
                    14.5f, Theme.INK));
            TextView s = Ui.text(getContext(),
                    (a.isMatrix() ? "Matrix" : "XMPP") + " · " + a.host(), 11.5f, Theme.SUB);
            s.setPadding(0, Ui.dp(getContext(), 3), 0, 0);
            mid.addView(s);
            if (a.id.equals(account.id)) {
                TextView tag = Ui.title(getContext(), "使用中", 10, Theme.ON_ACCENT);
                tag.setPadding(Ui.dp(getContext(), 8), Ui.dp(getContext(), 4), Ui.dp(getContext(), 8),
                        Ui.dp(getContext(), 4));
                tag.setTypeface(Theme.BLACK);
                tag.setBackground(Theme.panel(getContext(), Theme.ACCENT, Theme.LINE, 5, 1.2f, 1.5f));
                r.addView(tag);
            }
            Ui.press(r, () -> {
                if (!a.id.equals(account.id)) {
                    core.accounts.setCurrent(a.id);
                    core.connect(a);
                    account = a;
                    host.onSwitched(a);
                }
            });
            box.addView(r);
            box.addView(Ui.hair(getContext(), 18));

            LinearLayout util = Ui.row(getContext());
            util.setPadding(Ui.dp(getContext(), 16), 0, Ui.dp(getContext(), 12), Ui.dp(getContext(), 10));
            TextView out = Ui.text(getContext(), "退出这个账号", 12, Theme.DANGER);
            out.setPadding(0, Ui.dp(getContext(), 4), 0, Ui.dp(getContext(), 4));
            Ui.tap(out, () -> confirmLogout(acc));
            util.addView(out);
            box.addView(util);
        }
        LinearLayout add = Ui.row(getContext());
        add.setPadding(Ui.dp(getContext(), 16), Ui.dp(getContext(), 14), Ui.dp(getContext(), 16),
                Ui.dp(getContext(), 14));
        add.addView(Ui.icon(getContext(), Glyph.PLUS, Theme.INK, 18));
        TextView label = Ui.title(getContext(), "添加另一个账号", 14.5f, Theme.INK);
        label.setTypeface(Theme.BOLD);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        llp.leftMargin = Ui.dp(getContext(), 10);
        add.addView(label, llp);
        Ui.tap(add, () -> {
            Intent i = new Intent(getContext(), SignInActivity.class);
            i.putExtra("add", true);
            getContext().startActivity(i);
        });
        box.addView(add);
    }

    private void confirmLogout(Account a) {
        Sheet.of((Activity) getContext()).title("退出 " + a.shortName())
                .note("只清本机登录状态，服务器消息不受影响。")
                .danger(Glyph.EXIT, "确定退出", () -> {
                    core.logout(a);
                    core.accounts.remove(a.id);
                    host.onLoggedOut();
                }).cancelRow().show();
    }

    private void loadAvatar(Ui.Avatar view, Account a) {
        if (view == null || a == null) return;
        String url = a.avatarUrl == null ? "" : a.avatarUrl;
        if (url.isEmpty()) {
            view.bitmap(null);
            return;
        }
        Bitmap hit = ImageCache.get(getContext()).peek(url);
        if (hit != null) {
            view.bitmap(hit);
            return;
        }
        view.bitmap(null);
        final String key = a.id + "|" + url;
        view.setTag(key);
        core.ensureBackend(a);
        ImageCache.get(getContext()).load(a.id, url, bmp -> {
            if (bmp != null && key.equals(view.getTag())) view.bitmap(bmp);
        });
    }

    private void refresh() {
        big.set(account.shortName());
        loadAvatar(big, account);
        nameView.setText(account.displayName == null || account.displayName.isEmpty()
                ? account.shortName() : account.displayName);
        idView.setText(account.userId == null || account.userId.isEmpty()
                ? account.username + "@" + account.host() : account.userId);
        protoView.setText(account.isMatrix() ? "MATRIX" : "XMPP");
    }

    private void copyId() {
        android.content.ClipboardManager cm =
                (android.content.ClipboardManager) getContext().getSystemService(Context.CLIPBOARD_SERVICE);
        String id = account.userId == null || account.userId.isEmpty()
                ? account.username + "@" + account.host() : account.userId;
        if (cm != null) cm.setPrimaryClip(android.content.ClipData.newPlainText("id", id));
        Ui.notice((Activity) getContext(), "ID 已复制");
    }

    private void editProfile() {
        Activity act = (Activity) getContext();
        LinearLayout box = Ui.col(getContext());
        box.setPadding(Ui.dp(getContext(), 20), 0, Ui.dp(getContext(), 20), Ui.dp(getContext(), 4));
        Ui.Field nick = Ui.field(getContext(), "昵称", "显示给别人看的名字");
        nick.setText(account.displayName);
        box.addView(nick.box);
        TextView av = Ui.text(getContext(), "顺手换一张头像（从相册选）", 12, Theme.ACCENT);
        av.setPadding(0, Ui.dp(getContext(), 14), 0, Ui.dp(getContext(), 14));
        Ui.tap(av, () -> {
            Intent i = new Intent(Intent.ACTION_GET_CONTENT);
            i.setType("image/*");
            act.startActivityForResult(i, 2001);
        });
        box.addView(av);
        Sheet s = Sheet.of(act).title("编辑资料").custom(box);
        s.item(Glyph.CHECK, "保存昵称", Theme.ACCENT, () -> {
            String n = nick.value();
            if (n.isEmpty()) {
                Ui.notice(act, "昵称不能空着");
                return;
            }
            core.ensureBackend(account).updateProfile(n, null, new ChatBackend.Callback<String>() {
                @Override
                public void onOk(String value) {
                    account.displayName = n;
                    core.accounts.save(account);
                    host.recreateAll();
                }

                @Override
                public void onErr(String message) {
                    Ui.notice(act, "改名失败：" + message);
                }
            });
        });
        s.cancelRow().show();
    }

    /** Inbox 把选好的图交回来，这里上传头像 */
    public void onPicked(Uri uri) {
        if (uri == null) return;
        Activity act = (Activity) getContext();
        new Thread(() -> {
            try {
                InputStream in = act.getContentResolver().openInputStream(uri);
                File f = new File(act.getCacheDir(), "avatar_" + System.currentTimeMillis() + ".jpg");
                FileOutputStream out = new FileOutputStream(f);
                byte[] buf = new byte[8192];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                in.close();
                out.close();
                core.ensureBackend(account).updateProfile(
                        account.displayName == null ? account.shortName() : account.displayName, f,
                        new ChatBackend.Callback<String>() {
                            @Override
                            public void onOk(String value) {
                                act.runOnUiThread(() -> {
                                    Ui.notice(act, "头像已更新");
                                    host.recreateAll();
                                });
                            }

                            @Override
                            public void onErr(String message) {
                                act.runOnUiThread(() -> Ui.notice(act, "头像没传上去：" + message));
                            }
                        });
            } catch (Exception e) {
                act.runOnUiThread(() -> Ui.notice(act, "图片读不出来"));
            }
        }).start();
    }
}
