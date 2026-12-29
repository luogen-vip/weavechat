package com.luogen.weavechat.core;

import org.json.JSONException;
import org.json.JSONObject;

/** 一个登录态账号，Matrix 或 XMPP。 */
public class Account {
    public static final String P_MATRIX = "matrix";
    public static final String P_XMPP = "xmpp";

    public String id = "";
    public String protocol = P_MATRIX;
    /** Matrix: homeserver base url(https://host)；XMPP: domain 或 host:port */
    public String server = "";
    public String userId = "";
    public String username = "";
    public String displayName = "";
    public String avatarUrl = "";
    public String token = "";
    public String deviceId = "";
    /** 仅 XMPP 需要，落盘时用 Keystore 加密 */
    public String password = "";
    public String extra = "";
    /** 浏览器授权（MAS/OAuth）拿到的续期凭证与过期时间 */
    public String refreshToken = "";
    public long tokenExpiry = 0L;
    public String oauthClientId = "";
    public String oauthTokenEndpoint = "";
    /** 本地加密库的随机口令，用 Keystore 加密后落盘；只在本机使用 */
    public String cryptoPass = "";
    public boolean autoConnect = true;

    public boolean isMatrix() { return P_MATRIX.equals(protocol); }

    public String shortName() {
        if (displayName != null && !displayName.isEmpty()) return displayName;
        String u = userId == null ? "" : userId;
        int at = u.indexOf('@');
        if (at == 0) {
            int colon = u.indexOf(':');
            return colon > 1 ? u.substring(1, colon) : u.substring(1);
        }
        int at2 = u.indexOf('@');
        return at2 > 0 ? u.substring(0, at2) : u;
    }

    public String host() {
        String s = server == null ? "" : server;
        if (isMatrix()) {
            String h = s.replaceFirst("^https?://", "");
            int slash = h.indexOf('/');
            return slash > 0 ? h.substring(0, slash) : h;
        }
        String h = s;
        int slash = h.indexOf('/');
        if (slash > 0) h = h.substring(0, slash);
        return h;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("protocol", protocol);
            o.put("server", server);
            o.put("userId", userId);
            o.put("username", username);
            o.put("displayName", displayName);
            o.put("avatarUrl", avatarUrl);
            o.put("token", CryptoBox.enc(token));
            o.put("deviceId", deviceId);
            o.put("password", CryptoBox.enc(password));
            o.put("extra", extra);
            o.put("refreshToken", CryptoBox.enc(refreshToken));
            o.put("tokenExpiry", tokenExpiry);
            o.put("oauthClientId", oauthClientId);
            o.put("oauthTokenEndpoint", oauthTokenEndpoint);
            o.put("cryptoPass", CryptoBox.enc(cryptoPass));
            o.put("autoConnect", autoConnect);
        } catch (JSONException ignored) {
        }
        return o;
    }

    public static Account fromJson(JSONObject o) {
        Account a = new Account();
        a.id = o.optString("id");
        a.protocol = o.optString("protocol", P_MATRIX);
        a.server = o.optString("server");
        a.userId = o.optString("userId");
        a.username = o.optString("username");
        a.displayName = o.optString("displayName");
        a.avatarUrl = o.optString("avatarUrl");
        a.token = CryptoBox.dec(o.optString("token"));
        a.deviceId = o.optString("deviceId");
        a.password = CryptoBox.dec(o.optString("password"));
        a.extra = o.optString("extra");
        a.refreshToken = CryptoBox.dec(o.optString("refreshToken"));
        a.tokenExpiry = o.optLong("tokenExpiry", 0L);
        a.oauthClientId = o.optString("oauthClientId");
        a.oauthTokenEndpoint = o.optString("oauthTokenEndpoint");
        a.cryptoPass = CryptoBox.dec(o.optString("cryptoPass"));
        a.autoConnect = o.optBoolean("autoConnect", true);
        return a;
    }
}
