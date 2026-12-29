package com.luogen.weavechat.ui4;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.luogen.weavechat.core.Account;
import com.luogen.weavechat.core.Core;
import com.luogen.weavechat.proto.MatrixBackend;

/** 网页注册 / 登录容器：服务器自己的页面在这里打开，抓到令牌就换成本机登录态。 */
public class WebActivity extends Activity {

    private WebView web;
    private EditText bar;
    private TextView tip, backHome;
    private String server = "";
    private String home = "";
    private boolean handled;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        Theme.load(this);
        Theme.window(this);
        server = getIntent().getStringExtra("server");
        if (server == null) server = "";
        String url = getIntent().getStringExtra("url");
        home = url == null ? "" : url;
        boolean register = getIntent().getBooleanExtra("register", true);

        LinearLayout root = Ui.col(this);
        root.setBackgroundColor(Theme.BG);

        LinearLayout top = Ui.row(this);
        top.setPadding(Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 10), Ui.dp(this, 6));
        root.addView(top);
        top.addView(Ui.iconButton(this, Glyph.BACK, this::finish));

        LinearLayout barBox = Ui.row(this);
        barBox.setBackground(Theme.panel(this, Theme.SURF, Theme.LINE, 12, 1.5f, 3f));
        barBox.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 4), 0);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, Ui.dp(this, 40), 1f);
        top.addView(barBox, blp);
        bar = new EditText(this);
        bar.setText(url);
        bar.setTextSize(11.5f);
        bar.setSingleLine(true);
        bar.setSelectAllOnFocus(true);
        bar.setTextColor(Theme.SUB);
        bar.setBackground(null);
        bar.setImeOptions(EditorInfo.IME_ACTION_GO);
        bar.setInputType(android.text.InputType.TYPE_TEXT_VARIATION_URI);
        bar.setPadding(Ui.dp(this, 4), 0, Ui.dp(this, 6), 0);
        bar.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO
                    || (event != null && event.getKeyCode() == android.view.KeyEvent.KEYCODE_ENTER)) {
                go();
                return true;
            }
            return false;
        });
        barBox.addView(bar, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));
        barBox.addView(Ui.iconButton(this, Glyph.CHEVRON, Theme.ACCENT, this::go));

        LinearLayout tipRow = Ui.row(this);
        tipRow.setGravity(Gravity.CENTER_VERTICAL);
        tipRow.setPadding(Ui.dp(this, 18), Ui.dp(this, 2), Ui.dp(this, 12), Ui.dp(this, 6));
        root.addView(tipRow);
        tip = Ui.text(this, register ? "这是服务器自己的注册页，注册完会自动接回客户端" : "这是服务器自己的登录页，登录后令牌会自动回传",
                10.5f, Theme.SUB);
        tipRow.addView(tip, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        backHome = Ui.pill(this, "回服务器页", false, () -> {
            if (home != null && !home.isEmpty()) web.loadUrl(home);
        });
        backHome.setVisibility(View.GONE);
        tipRow.addView(backHome);

        FrameLayout box = new FrameLayout(this);
        root.addView(box, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        web = new WebView(this);
        web.setBackgroundColor(Theme.BG);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);
        box.addView(web, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        ProgressBar pb = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        pb.setIndeterminate(true);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                Ui.dp(this, 2));
        plp.gravity = Gravity.TOP;
        box.addView(pb, plp);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public void onPageStarted(WebView v, String u, Bitmap f) {
                bar.setText(u);
                pb.setVisibility(View.VISIBLE);
            }

            @Override
            public void onPageFinished(WebView v, String u) {
                pb.setVisibility(View.GONE);
                if (!bar.hasFocus()) bar.setText(u);
                updateWhere(u);
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, String u) {
                if (catchToken(u)) return true;
                if (u != null && u.startsWith("http")) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(u)));
                } catch (Exception ignored) {
                }
                return true;
            }
        });
        web.loadUrl(url == null ? "about:blank" : url);
        Ui.insets(root);
        setContentView(root);
    }

    /** 地址栏回车 / 点箭头：输入什么就去哪，别让地址栏变成摆设 */
    private void go() {
        String u = normalize(bar.getText().toString());
        if (u.isEmpty() || "https://".equals(u)) return;
        bar.clearFocus();
        android.view.inputmethod.InputMethodManager im =
                (android.view.inputmethod.InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (im != null) im.hideSoftInputFromWindow(bar.getWindowToken(), 0);
        web.loadUrl(u);
    }

    private void updateWhere(String u) {
        try {
            String a = Uri.parse(home).getHost();
            String b = Uri.parse(u).getHost();
            boolean away = a != null && b != null && !a.equals(b);
            backHome.setVisibility(away ? View.VISIBLE : View.GONE);
            if (away) {
                tip.setText("已离开服务器页面（" + b + "），点右边可回去");
                tip.setTextColor(Theme.DANGER);
            } else {
                tip.setTextColor(Theme.SUB);
            }
        } catch (Exception ignored) {
        }
    }

    private String normalize(String u) {
        String s = u == null ? "" : u.trim();
        if (s.isEmpty()) return "";
        if (s.startsWith("http")) return s;
        boolean domain = s.contains(".") && !s.contains(" ");
        if (!domain) return "https://www.bing.com/search?q=" + Uri.encode(s);
        return "https://" + s;
    }

    private boolean catchToken(String u) {
        if (handled || TextUtils.isEmpty(u)) return false;
        Uri uri = Uri.parse(u);
        String token = uri.getQueryParameter("loginToken");
        if (token == null) token = uri.getQueryParameter("login_token");
        if (token == null) token = uri.getQueryParameter("token");
        if (token == null && uri.getFragment() != null) {
            String f = uri.getFragment();
            int i = f.indexOf("loginToken=");
            if (i >= 0) {
                token = f.substring(i + "loginToken=".length());
                int amp = token.indexOf('&');
                if (amp > 0) token = token.substring(0, amp);
            }
        }
        if (TextUtils.isEmpty(token)) return false;
        handled = true;
        final String tk = token;
        tip.setText("拿到登录令牌，正在完成登录…");
        new Thread(() -> {
            try {
                Account a = MatrixBackend.loginWithToken(server, tk);
                Core core = Core.get(this);
                core.accounts.save(a);
                core.accounts.setCurrent(a.id);
                runOnUiThread(() -> {
                    Intent data = new Intent();
                    data.putExtra("account_id", a.id);
                    setResult(RESULT_OK, data);
                    finish();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    handled = false;
                    tip.setText("令牌登录没成功：" + e.getMessage());
                });
            }
        }).start();
        return true;
    }

    @Override
    public void onBackPressed() {
        if (Sheet.closeTop(this)) return;
        if (web != null && web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }
}
