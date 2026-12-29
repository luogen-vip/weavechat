package com.luogen.weavechat.ui4;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.luogen.weavechat.core.Account;
import com.luogen.weavechat.core.Core;
import com.luogen.weavechat.proto.MatrixBackend;
import com.luogen.weavechat.proto.OAuth;
import com.luogen.weavechat.service.LinkService;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;

/**
 * 浏览器授权：本地起一个回环端口收 code，浏览器里完成 MAS 登录/同意后自动回来换令牌。
 * 这就是 FluffyChat 那种「点一下就跳到服务器自己的登录页」的做法。
 */
public class SsoActivity extends Activity {

    private TextView status;
    private String server;
    private String base;
    private String issuerHint = "";
    private String lastUrl = "";
    private volatile boolean done;
    private volatile ServerSocket serverSocket;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Theme.load(this);
        Theme.window(this);
        server = getIntent().getStringExtra("server");
        if (server == null) server = "";
        String baseHint = getIntent().getStringExtra("base");
        issuerHint = getIntent().getStringExtra("issuer");
        if (issuerHint == null) issuerHint = "";
        base = OAuth.homeserver(server, baseHint);
        setContentView(build());
        start();
    }

    private ViewGroup build() {
        LinearLayout page = Ui.col(this);
        page.setBackground(Theme.canvas());
        page.setPadding(Ui.dp(this, 20), Ui.dp(this, 14), Ui.dp(this, 20), Ui.dp(this, 20));

        LinearLayout bar = Ui.row(this);
        page.addView(bar);
        bar.addView(Ui.iconButton(this, Glyph.BACK, this::finish));
        TextView t = Ui.title(this, "浏览器授权", 22, Theme.INK);
        t.setTypeface(Theme.BLACK);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tlp.leftMargin = Ui.dp(this, 10);
        bar.addView(t, tlp);

        String shown = issuerHint.isEmpty() ? base : issuerHint;
        TextView sub = Ui.text(this, "会打开 " + shown.replaceFirst("^https?://", "")
                + " 自己的登录 / 授权页。登录并同意后，授权结果会自动回到织语，不用手填密码。", 13, Theme.SUB);
        sub.setLineSpacing(Ui.dp(this, 4), 1f);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.topMargin = Ui.dp(this, 18);
        page.addView(sub, slp);

        LinearLayout card = Ui.col(this);
        card.setBackground(Theme.panel(this, Theme.SURF, Theme.LINE, 16, 1.5f, 5f));
        card.setPadding(Ui.dp(this, 18), Ui.dp(this, 18), Ui.dp(this, 18), Ui.dp(this, 16));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.topMargin = Ui.dp(this, 18);
        page.addView(card, clp);

        status = Ui.text(this, "正在准备授权…", 14, Theme.INK);
        status.setLineSpacing(Ui.dp(this, 5), 1f);
        card.addView(status);

        TextView hint = Ui.text(this, "浏览器里如果显示「继续前往 织语 WeaveChat」，点继续即可。"
                + "完成后回到这里，会自动进入消息页。", 12, Theme.SUB);
        hint.setLineSpacing(Ui.dp(this, 4), 1f);
        hint.setPadding(0, Ui.dp(this, 10), 0, 0);
        card.addView(hint);

        LinearLayout row = Ui.row(this);
        row.setPadding(0, Ui.dp(this, 18), 0, 0);
        page.addView(row);
        row.addView(Ui.pill(this, "重新打开浏览器", true, this::reopen));
        LinearLayout.LayoutParams glp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                Ui.dp(this, 40));
        glp.leftMargin = Ui.dp(this, 10);
        row.addView(Ui.outline(this, "复制链接", this::copyUrl), glp);
        return page;
    }

    private void start() {
        if (base.isEmpty()) {
            status.setText("服务器地址是空的，退回去重新填。");
            return;
        }
        new Thread(() -> {
            ServerSocket ss = null;
            try {
                runOnUiThread(() -> status.setText("正在确认 " + server + " 的登录方式…"));
                OAuth.Meta meta = OAuth.discoverAny(server, base, issuerHint);
                if (meta == null) {
                    fail("连不上这台服务器的浏览器授权入口。\n\n"
                            + "已经试过：\n· " + base + " 的 /_matrix/client/v1/auth_metadata\n"
                            + (issuerHint.isEmpty() ? "" : "· " + issuerHint + " 的 openid-configuration\n")
                            + "\n可能是网络访问不到它，或者它确实还是老式 SSO。"
                            + "可以先用它的网页版，或换一台支持密码登录的服务器。");
                    return;
                }
                if (meta.issuer != null && !meta.issuer.isEmpty() && issuerHint.isEmpty()) {
                    issuerHint = meta.issuer;
                }
                runOnUiThread(() -> status.setText("正在向服务器注册这个客户端…"));
                ss = new ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"));
                serverSocket = ss;
                int port = ss.getLocalPort();
                String redirect = "http://127.0.0.1:" + port + "/callback";
                String clientId = OAuth.register(meta, redirect);
                String verifier = OAuth.verifier();
                String state = OAuth.state();
                String device = OAuth.deviceId();
                String url = OAuth.authorizeUrl(meta, clientId, redirect,
                        OAuth.scope(device), state, OAuth.challenge(verifier));
                lastUrl = url;
                runOnUiThread(() -> {
                    status.setText("已在浏览器打开授权页。\n如果没看到浏览器，点下面的「重新打开浏览器」。");
                    open(url);
                });

                ss.setSoTimeout(5 * 60 * 1000);
                String code = null;
                String err = null;
                while (code == null && err == null) {
                    try (Socket s = ss.accept()) {
                        s.setSoTimeout(15000);
                        BufferedReader in = new BufferedReader(new InputStreamReader(s.getInputStream(), "UTF-8"));
                        String first = in.readLine();
                        if (first == null || !first.startsWith("GET ")) continue;
                        String target = first.split(" ")[1];
                        int q = target.indexOf('?');
                        String path = q >= 0 ? target.substring(0, q) : target;
                        if (!path.startsWith("/callback")) {
                            reply(s, "织语", "这个地址只是授权回调，请回到织语。");
                            continue;
                        }
                        String query = q >= 0 ? target.substring(q + 1) : "";
                        String gotState = param(query, "state");
                        code = param(query, "code");
                        err = param(query, "error_description");
                        if (err == null) err = param(query, "error");
                        if (state != null && gotState != null && !state.equals(gotState)) {
                            reply(s, "授权失败", "state 不匹配，请重新发起。");
                            throw new Exception("授权 state 不匹配，出于安全已中止");
                        }
                        if (code != null) {
                            reply(s, "登录完成", "可以回到织语了，正在自动进入消息页。");
                        } else {
                            reply(s, "授权没有完成", err == null ? "没有拿到授权码。" : err);
                        }
                    }
                }
                if (code == null) {
                    fail("浏览器里的授权没有完成：" + (err == null ? "超时" : err));
                    return;
                }
                runOnUiThread(() -> status.setText("拿到授权码，正在换取登录凭证…"));
                JSONObject tok = OAuth.exchange(meta, clientId, code, redirect, verifier);
                Account a = null;
                Exception last = null;
                for (String b : OAuth.candidates(server, base)) {
                    try {
                        a = OAuth.account(b, meta, clientId, tok);
                        base = b;
                        break;
                    } catch (Exception e) {
                        last = e;
                    }
                }
                if (a == null) throw last == null ? new Exception("拿不到账号信息") : last;
                if (done) return;
                final Account acc = a;
                runOnUiThread(() -> done(acc));
            } catch (Exception e) {
                String m = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                fail("授权没成功：" + m);
            } finally {
                try {
                    if (ss != null) ss.close();
                } catch (Exception ignored) {
                }
            }
        }, "weavechat-sso").start();
    }

    private void done(Account a) {
        done = true;
        Core core = Core.get(this);
        core.accounts.save(a);
        core.accounts.setCurrent(a.id);
        remember(a.host());
        try {
            startForegroundService(new Intent(this, LinkService.class));
        } catch (Exception ignored) {
        }
        core.connect(a);
        status.setText("已登录：" + a.userId + "，正在进入…");
        status.postDelayed(() -> {
            Intent i = new Intent(this, InboxActivity.class);
            i.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
            startActivity(i);
            finish();
        }, 500);
    }

    private void remember(String host) {
        if (host == null || host.isEmpty()) return;
        String key = "recent_matrix";
        String old = getSharedPreferences("weavechat", MODE_PRIVATE).getString(key, "");
        StringBuilder sb = new StringBuilder(host).append('\n');
        int n = 1;
        for (String line : old.split("\n")) {
            if (line.isEmpty() || line.equals(host)) continue;
            if (n++ >= 6) break;
            sb.append(line).append('\n');
        }
        getSharedPreferences("weavechat", MODE_PRIVATE).edit().putString(key, sb.toString()).apply();
    }

    private void reopen() {
        if (lastUrl.isEmpty()) {
            status.setText("授权链接还没准备好，稍等一下再点。");
            return;
        }
        open(lastUrl);
    }

    private void open(String url) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            status.setText("没找到浏览器。可以复制链接到浏览器打开：\n" + url);
        }
    }

    private void copyUrl() {
        if (lastUrl.isEmpty()) return;
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("url", lastUrl));
        Ui.notice(this, "授权链接已复制");
    }

    private void fail(String msg) {
        runOnUiThread(() -> status.setText(msg));
    }

    private static String param(String query, String key) {
        for (String kv : query.split("&")) {
            int e = kv.indexOf('=');
            if (e <= 0) continue;
            if (kv.substring(0, e).equals(key)) {
                try {
                    return URLDecoder.decode(kv.substring(e + 1), "UTF-8");
                } catch (Exception ignored) {
                    return kv.substring(e + 1);
                }
            }
        }
        return null;
    }

    private static void reply(Socket s, String title, String body) {
        try {
            String html = "<!doctype html><meta charset='utf-8'><meta name='viewport' content='width=device-width'>"
                    + "<title>" + title + "</title><body style='font-family:sans-serif;padding:32px;line-height:1.7'>"
                    + "<h2>" + title + "</h2><p>" + body + "</p></body>";
            byte[] bytes = html.getBytes("UTF-8");
            OutputStream out = s.getOutputStream();
            out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: "
                    + bytes.length + "\r\nConnection: close\r\n\r\n").getBytes("UTF-8"));
            out.write(bytes);
            out.flush();
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        done = true;
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (Exception ignored) {
        }
    }
}
