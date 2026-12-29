package com.luogen.weavechat.proto;

import android.util.Base64;

import com.luogen.weavechat.core.Account;

import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.concurrent.TimeUnit;

import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * Matrix 的下一代登录（MSC2965 / MAS）：动态注册客户端 → 浏览器授权（PKCE）→
 * 本地回环收授权码 → 换 access token。第三方客户端也能完成，不再只能「打开网页看看」。
 */
public final class OAuth {

    public static final String CLIENT_URI = "https://github.com/luogen-vip/weavechat";
    public static final String REDIRECT = "http://127.0.0.1:";

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build();

    private OAuth() {
    }

    public static class Meta {
        public String issuer = "";
        public String authorization = "";
        public String token = "";
        public String registration = "";
        public String account = "";
    }

    /** 读 homeserver 的 /_matrix/client/v1/auth_metadata；没有就返回 null。 */
    public static Meta discover(String base) {
        try {
            String body = get(base + "/_matrix/client/v1/auth_metadata");
            if (body == null) return null;
            return parse(new JSONObject(body));
        } catch (Exception e) {
            return null;
        }
    }

/**
     * 多路找认证元数据：先用登录页已经探测到的 homeserver / issuer，
     * 再退回自己解析域名。手机网络下 well-known 偶尔失败时也能接上。
     */
    /** 候选 homeserver，供 whoami 逐个试，防止拿到一个能出授权页却连不上 C-S API 的地址。 */
    public static java.util.List<String> candidates(String server, String baseHint) {
        java.util.LinkedHashSet<String> c = new java.util.LinkedHashSet<>();
        if (baseHint != null && !baseHint.isEmpty()) c.add(trim(baseHint));
        String d = MatrixBackend.discover(server);
        if (!d.isEmpty()) c.add(trim(d));
        String host = Addr.host(server);
        if (!host.isEmpty()) c.add("https://" + host);
        return new java.util.ArrayList<>(c);
    }

    /** 在候选地址里挑真正能应答 Matrix C-S API 的那一个（避免把营销站当 homeserver）。 */
    public static String homeserver(String server, String baseHint) {
        java.util.LinkedHashSet<String> cands = new java.util.LinkedHashSet<>();
        if (baseHint != null && !baseHint.isEmpty()) cands.add(trim(baseHint));
        String d = MatrixBackend.discover(server);
        if (!d.isEmpty()) cands.add(trim(d));
        String host = Addr.host(server);
        if (!host.isEmpty()) cands.add("https://" + host);
        for (String c : cands) {
            String body = get(c + "/_matrix/client/versions");
            if (body != null && body.contains("versions")) return c;
        }
        return cands.isEmpty() ? "" : cands.iterator().next();
    }

    public static Meta discoverAny(String server, String baseHint, String issuerHint) {
        java.util.LinkedHashSet<String> bases = new java.util.LinkedHashSet<>();
        if (baseHint != null && !baseHint.isEmpty()) bases.add(trim(baseHint));
        String byServer = MatrixBackend.discover(server);
        if (!byServer.isEmpty()) bases.add(trim(byServer));
        String host = Addr.host(server);
        if (!host.isEmpty()) bases.add("https://" + host);
        for (String b : bases) {
            Meta m = discover(b);
            if (m != null) return m;
        }
        if (issuerHint != null && !issuerHint.isEmpty()) {
            Meta m = discoverIssuer(issuerHint);
            if (m != null) return m;
        }
        // 最后再试一次 issuer 的 account 域名（MAS 常见 /account）
        if (issuerHint != null && !issuerHint.isEmpty()) {
            try {
                java.net.URL u = new java.net.URL(trim(issuerHint));
                String root = u.getProtocol() + "://" + u.getHost()
                        + (u.getPort() > 0 ? ":" + u.getPort() : "");
                Meta m = discover(root);
                if (m != null) return m;
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static String trim(String s) {
        String v = s.trim();
        while (v.endsWith("/")) v = v.substring(0, v.length() - 1);
        return v;
    }

    /** 有的服务器只暴露 issuer 的 openid-configuration。 */
    public static Meta discoverIssuer(String issuer) {
        try {
            String b = issuer.endsWith("/") ? issuer.substring(0, issuer.length() - 1) : issuer;
            String body = get(b + "/.well-known/openid-configuration");
            if (body == null) return null;
            Meta m = parse(new JSONObject(body));
            if (m.authorization.isEmpty() || m.token.isEmpty()) return null;
            return m;
        } catch (Exception e) {
            return null;
        }
    }

    private static Meta parse(JSONObject o) {
        Meta m = new Meta();
        m.issuer = o.optString("issuer");
        m.authorization = o.optString("authorization_endpoint");
        m.token = o.optString("token_endpoint");
        m.registration = o.optString("registration_endpoint");
        m.account = o.optString("account_management_uri");
        if (m.authorization.isEmpty() || m.token.isEmpty() || m.registration.isEmpty()) return null;
        return m;
    }

    public static String register(Meta m, String redirectUri) throws Exception {
        JSONObject b = new JSONObject();
        b.put("client_name", "织语 WeaveChat");
        b.put("client_uri", CLIENT_URI);
        b.put("redirect_uris", new org.json.JSONArray().put(redirectUri));
        b.put("grant_types", new org.json.JSONArray().put("authorization_code").put("refresh_token"));
        b.put("response_types", new org.json.JSONArray().put("code"));
        b.put("token_endpoint_auth_method", "none");
        b.put("application_type", "native");
        RequestBody body = RequestBody.create(b.toString(),
                okhttp3.MediaType.parse("application/json; charset=utf-8"));
        Request req = new Request.Builder().url(m.registration).post(body).build();
        try (Response resp = HTTP.newCall(req).execute()) {
            String text = resp.body() == null ? "" : resp.body().string();
            if (!resp.isSuccessful()) throw new IOException("注册客户端失败：" + shortJson(text));
            JSONObject o = new JSONObject(text);
            String id = o.optString("client_id");
            if (id.isEmpty()) throw new IOException("服务器没给 client_id");
            return id;
        }
    }

    public static String verifier() {
        byte[] b = new byte[48];
        new SecureRandom().nextBytes(b);
        return Base64.encodeToString(b, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    public static String challenge(String verifier) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] d = md.digest(verifier.getBytes("US-ASCII"));
            return Base64.encodeToString(d, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    public static String state() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        return Base64.encodeToString(b, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    public static String deviceId() {
        byte[] b = new byte[5];
        new SecureRandom().nextBytes(b);
        StringBuilder sb = new StringBuilder("WVC");
        for (byte x : b) sb.append(String.format("%02X", x));
        return sb.toString();
    }

    public static String scope(String deviceId) {
        return "openid urn:matrix:client:api:* urn:matrix:client:device:" + deviceId;
    }

    public static String authorizeUrl(Meta m, String clientId, String redirectUri,
                                      String scope, String state, String challenge) {
        return m.authorization
                + (m.authorization.contains("?") ? "&" : "?")
                + "client_id=" + enc(clientId)
                + "&redirect_uri=" + enc(redirectUri)
                + "&response_type=code"
                + "&response_mode=query"
                + "&scope=" + enc(scope)
                + "&state=" + enc(state)
                + "&code_challenge=" + enc(challenge)
                + "&code_challenge_method=S256";
    }

    public static JSONObject exchange(Meta m, String clientId, String code,
                                      String redirectUri, String verifier) throws Exception {
        FormBody body = new FormBody.Builder()
                .add("grant_type", "authorization_code")
                .add("code", code)
                .add("redirect_uri", redirectUri)
                .add("client_id", clientId)
                .add("code_verifier", verifier)
                .build();
        Request req = new Request.Builder().url(m.token).post(body).build();
        try (Response resp = HTTP.newCall(req).execute()) {
            String text = resp.body() == null ? "" : resp.body().string();
            if (!resp.isSuccessful()) throw new IOException("换取令牌失败：" + shortJson(text));
            return new JSONObject(text);
        }
    }

    /** 用 access token 查 whoami，拿到真实 user_id / device_id，组装成账号。 */
    public static Account account(String base, Meta m, String clientId, JSONObject tok) throws Exception {
        String access = tok.optString("access_token");
        if (access.isEmpty()) throw new IOException("服务器没返回 access_token");
        JSONObject who = new JSONObject();
        Request req = new Request.Builder()
                .url(base + "/_matrix/client/v3/account/whoami")
                .header("Authorization", "Bearer " + access).build();
        try (Response resp = HTTP.newCall(req).execute()) {
            String text = resp.body() == null ? "" : resp.body().string();
            if (!resp.isSuccessful()) throw new IOException("令牌无效：" + shortJson(text));
            who = new JSONObject(text);
        }
        Account a = new Account();
        a.protocol = Account.P_MATRIX;
        a.server = base;
        a.token = access;
        a.userId = who.optString("user_id");
        a.deviceId = who.optString("device_id");
        if (a.deviceId.isEmpty()) a.deviceId = tok.optString("device_id");
        a.username = localpart(a.userId);
        a.displayName = a.username;
        a.refreshToken = tok.optString("refresh_token");
        long ttl = tok.optLong("expires_in", 0);
        a.tokenExpiry = ttl > 0 ? System.currentTimeMillis() + ttl * 1000L : 0;
        a.oauthClientId = clientId;
        a.oauthTokenEndpoint = m.token;
        a.id = "mx_" + System.currentTimeMillis();
        return a;
    }

    /** 快过期就续一次；失败不抛，让上层拿到 401 再说话。 */
    public static synchronized String token(Account a) {
        if (a == null || a.token == null) return "";
        boolean expiring = a.tokenExpiry > 0 && System.currentTimeMillis() > a.tokenExpiry - 60_000L;
        if (!expiring || a.refreshToken == null || a.refreshToken.isEmpty()
                || a.oauthTokenEndpoint == null || a.oauthTokenEndpoint.isEmpty()) {
            return a.token;
        }
        try {
            FormBody body = new FormBody.Builder()
                    .add("grant_type", "refresh_token")
                    .add("refresh_token", a.refreshToken)
                    .add("client_id", a.oauthClientId == null ? "" : a.oauthClientId)
                    .build();
            Request req = new Request.Builder().url(a.oauthTokenEndpoint).post(body).build();
            try (Response resp = HTTP.newCall(req).execute()) {
                String text = resp.body() == null ? "" : resp.body().string();
                if (!resp.isSuccessful()) return a.token;
                JSONObject o = new JSONObject(text);
                String t = o.optString("access_token");
                if (t.isEmpty()) return a.token;
                a.token = t;
                String r = o.optString("refresh_token");
                if (!r.isEmpty()) a.refreshToken = r;
                long ttl = o.optLong("expires_in", 0);
                a.tokenExpiry = ttl > 0 ? System.currentTimeMillis() + ttl * 1000L : 0;
                return t;
            }
        } catch (Exception e) {
            return a.token;
        }
    }

    private static String get(String url) {
        try {
            Request req = new Request.Builder().url(url).header("Accept", "application/json").build();
            try (Response resp = HTTP.newCall(req).execute()) {
                if (!resp.isSuccessful() || resp.body() == null) return null;
                return resp.body().string();
            }
        } catch (Exception e) {
            return null;
        }
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private static String localpart(String userId) {
        if (userId == null) return "";
        String s = userId.startsWith("@") ? userId.substring(1) : userId;
        int c = s.indexOf(':');
        return c > 0 ? s.substring(0, c) : s;
    }

    private static String shortJson(String text) {
        if (text == null) return "";
        try {
            JSONObject o = new JSONObject(text);
            String e = o.optString("error_description");
            if (e.isEmpty()) e = o.optString("error");
            if (!e.isEmpty()) return e;
        } catch (Exception ignored) {
        }
        return text.length() > 160 ? text.substring(0, 160) : text;
    }
}
