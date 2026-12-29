package com.luogen.weavechat.proto;

import com.luogen.weavechat.core.Account;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 服务器能力探测：先弄清这台服务器到底怎么登录、怎么注册，再决定是直接连还是跳网页。
 * 只做有依据的判断——探测到的地址才算「确认」，猜的一律标记成未确认。
 */
public final class AuthDiscovery {

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .followRedirects(true)
            .build();

    private AuthDiscovery() {
    }

    // ---------------- Matrix ----------------

    public static AuthInfo matrix(String serverInput) {
        AuthInfo a = new AuthInfo();
        a.protocol = Account.P_MATRIX;
        a.server = serverInput == null ? "" : serverInput.trim();
        String host = Addr.host(a.server);
        if (host.isEmpty()) {
            a.error = "服务器地址是空的";
            return a;
        }
        a.baseUrl = MatrixBackend.discover(a.server);

        JSONObject wk = getJson("https://" + host + "/.well-known/matrix/client");
        if (wk == null && !host.startsWith("www.")) {
            wk = getJson("https://www." + host + "/.well-known/matrix/client");
        }
        if (wk != null) {
            JSONObject hs = wk.optJSONObject("m.homeserver");
            if (hs != null && !hs.optString("base_url").isEmpty()) {
                String b = hs.optString("base_url");
                while (b.endsWith("/")) b = b.substring(0, b.length() - 1);
                a.baseUrl = b;
            }
            JSONObject auth = wk.optJSONObject("m.authentication");
            if (auth == null) auth = wk.optJSONObject("org.matrix.msc2965.authentication");
            if (auth != null) a.issuer = auth.optString("issuer", "");
        }

        JSONObject ver = getJson(a.baseUrl + "/_matrix/client/versions");
        a.isServer = ver != null && ver.has("versions");

        JSONObject login = getJson(a.baseUrl + "/_matrix/client/v3/login");
        List<String> flows = flowTypes(login);
        a.password = flows.contains("m.login.password");
        a.sso = flows.contains("m.login.sso") || flows.contains("m.login.sso_oauth");

        Response reg = get(a.baseUrl + "/_matrix/client/v3/register?kind=user");
        List<String> regFlows = new ArrayList<>();
        if (reg != null) {
            try {
                String text = reg.body() == null ? "" : reg.body().string();
                JSONObject o = text.isEmpty() ? null : new JSONObject(text);
                regFlows = flowTypes(o);
                boolean forbidden = reg.code() == 403;
                a.registerClient = !forbidden && regFlows.contains("m.login.dummy");
                a.registerToken = !forbidden && regFlows.contains("m.login.registration_token");
                a.registerNeedsWeb = forbidden || (!a.registerClient && !a.registerToken);
            } catch (Exception ignored) {
            } finally {
                reg.close();
            }
        }

        // 网页地址：优先用服务器自己声明的认证页（MAS 的 issuer / 它自己的 Element）
        // 绝不再往任意域名后面硬拼 #/register —— 那会跳到营销页
        if (!a.issuer.isEmpty()) {
            Page p = probePage(a.issuer);
            if (p != null) {
                a.webVerified = true;
                if (looksLikeWebClient(p.html)) {
                    String root = trimSlash(p.url);
                    a.loginUrl = root + "/#/login";
                    a.registerUrl = root + "/#/register";
                } else {
                    a.loginUrl = p.url;
                    Page regPage = probePage(trimSlash(p.url) + "/register");
                    a.registerUrl = regPage != null ? regPage.url : p.url;
                }
                a.sso = true;
            }
            // MAS 的账号注册在 /account/register，比 Element 的 #/register 更准
            Page mas = probePage(trimSlash(a.issuer) + "/account/register");
            if (mas != null) {
                a.registerUrl = trimSlash(a.issuer) + "/account/register";
                a.webVerified = true;
            }
        }
        if (a.loginUrl.isEmpty()) {
            Page base = probePage(trimSlash(a.baseUrl) + "/");
            if (base != null && looksLikeWebClient(base.html)) {
                String root = trimSlash(base.url);
                a.loginUrl = root + "/#/login";
                a.registerUrl = root + "/#/register";
                a.webVerified = true;
            }
        }

        if (a.registerUrl.isEmpty() && a.registerNeedsWeb && !a.baseUrl.isEmpty()) {
            Page root = probePage(trimSlash(a.baseUrl) + "/");
            if (root != null) a.registerUrl = root.url;
        }

        a.note = describe(a);
        return a;
    }

    /** 这个域名到底是不是 Matrix 服务器（用来纠正「用 XMPP 账号连 Matrix 服务器」） */
    public static boolean looksMatrix(String host) {
        if (host == null || host.isEmpty()) return false;
        JSONObject ver = getJson("https://" + host + "/_matrix/client/versions");
        return ver != null && ver.has("versions");
    }

    // ---------------- XMPP ----------------

    /** 一些服务器确实有公开的网页注册页，写死在这里比乱猜靠谱。 */
    private static final Map<String, String> XMPP_WEB = new LinkedHashMap<>();

    static {
        XMPP_WEB.put("jabber.org", "https://register.jabber.org/");
        XMPP_WEB.put("xmpp.jp", "https://www.xmpp.jp/register");
        XMPP_WEB.put("jabber.fr", "https://jabber.fr/inscription");
        XMPP_WEB.put("jabber.de", "https://www.jabber.de/registrieren");
    }

    public static AuthInfo xmpp(String serverInput) {
        AuthInfo a = new AuthInfo();
        a.protocol = Account.P_XMPP;
        a.server = serverInput == null ? "" : serverInput.trim();
        String host = Addr.host(a.server);
        a.baseUrl = "xmpp://" + host;
        if (host.isEmpty()) {
            a.error = "服务器地址是空的";
            return a;
        }

        String known = XMPP_WEB.get(host.toLowerCase());
        if (known != null) {
            String ok = probeHtml(known);
            if (ok != null) {
                a.registerUrl = ok;
                a.loginUrl = ok;
                a.webVerified = true;
            }
        }

        if (a.registerUrl.isEmpty()) {
            String[] candidates = {
                    "https://" + host + "/register",
                    "https://" + host + "/signup",
                    "https://" + host + "/accounts/register",
                    "https://" + host + ":5281/register"
            };
            for (String u : candidates) {
                String ok = probeHtml(u);
                if (ok != null) {
                    a.registerUrl = ok;
                    a.loginUrl = ok;
                    a.webVerified = true;
                    break;
                }
            }
        }

        if (a.registerUrl.isEmpty()) {
            String root = probeHtml("https://" + host + "/");
            if (root != null) {
                a.registerUrl = root;
                a.loginUrl = root;
            }
        }

        // XMPP 正常都允许客户端登录，注册要看服务器；具体能不能注册由 XEP-0077 在真正注册时判断
        a.password = true;
        a.registerClient = true;
        a.note = describe(a);
        return a;
    }

    // ---------------- 公共 ----------------

    private static String describe(AuthInfo a) {
        StringBuilder sb = new StringBuilder();
        if (Account.P_MATRIX.equals(a.protocol)) {
            sb.append(a.password ? "支持客户端密码登录" : "不接受密码登录");
            if (a.sso) sb.append(a.password ? "，也支持浏览器授权" : "，用浏览器授权登录（会自动回到织语）");
            sb.append("；");
            if (a.registerClient) sb.append("可在客户端直接注册");
            else if (a.registerToken) sb.append("注册需要邀请令牌");
            else sb.append("注册要在服务器网页完成");
            if (a.registerUrl != null && !a.registerUrl.isEmpty()) {
                sb.append("（").append(a.webVerified ? "" : "地址未确认：").append(a.registerUrl).append("）");
            }
        } else {
            sb.append("XMPP：客户端可登录；注册能否在客户端完成取决于服务器");
            if (a.webVerified) sb.append("；它的网页注册页已找到");
            else if (!a.registerUrl.isEmpty()) sb.append("；只找到服务器主页，注册入口可能要自己找");
        }
        return sb.toString();
    }

    private static List<String> flowTypes(JSONObject o) {
        List<String> out = new ArrayList<>();
        if (o == null) return out;
        JSONArray flows = o.optJSONArray("flows");
        if (flows == null) return out;
        for (int i = 0; i < flows.length(); i++) {
            JSONObject f = flows.optJSONObject(i);
            if (f != null) out.add(f.optString("type"));
        }
        return out;
    }

    private static boolean looksLikeWebClient(String html) {
        String low = html.toLowerCase();
        boolean matrix = low.contains("matrix") || low.contains("element");
        boolean app = low.contains("id=\"root\"") || low.contains("id='root'")
                || low.contains("id=\"matrixchat\"") || low.contains("id='matrixchat'")
                || low.contains("matrix-react-sdk");
        return matrix && app;
    }

    private static String trimSlash(String s) {
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static JSONObject getJson(String url) {
        Response r = get(url);
        if (r == null) return null;
        try {
            if (!r.isSuccessful() || r.body() == null) return null;
            return new JSONObject(r.body().string());
        } catch (Exception e) {
            return null;
        } finally {
            r.close();
        }
    }

    static final class Page {
        final String url;
        final String html;

        Page(String url, String html) {
            this.url = url;
            this.html = html;
        }
    }

    /** 探测一个网页：必须是 200 且真是 HTML，带回跳转后的最终地址与内容 */
    private static Page probePage(String url) {
        if (url == null || !url.startsWith("http")) return null;
        Response r = get(url);
        if (r == null) return null;
        try {
            if (!r.isSuccessful()) return null;
            String ct = r.header("Content-Type", "");
            if (ct == null || !ct.toLowerCase().contains("text/html")) return null;
            String body = r.body() == null ? "" : r.body().string();
            return new Page(r.request().url().toString(), body);
        } catch (Exception e) {
            return null;
        } finally {
            r.close();
        }
    }

    private static String probeHtml(String url) {
        Page p = probePage(url);
        return p == null ? null : p.url;
    }

    private static Response get(String url) {
        try {
            return HTTP.newCall(new Request.Builder().url(url).get().build()).execute();
        } catch (Exception e) {
            return null;
        }
    }
}
