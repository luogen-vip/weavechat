package com.luogen.weavechat.core;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 账号列表与全局设置，存 SharedPreferences。 */
public class AccountStore {
    private static final String PREF = "weavechat";
    private static final String K_ACCOUNTS = "accounts";
    private static final String K_CURRENT = "current_account";

    public static final String S_STYLE = "ui_style";        // custom / native
    public static final String S_NOTIFY = "notify_enabled";
    public static final String S_READ_RECEIPT = "send_read_receipts";
    public static final String S_SEND_ON_ENTER = "send_on_enter";
    public static final String S_SHOW_TYPING = "send_typing";

    private final SharedPreferences sp;

    public AccountStore(Context ctx) {
        sp = ctx.getApplicationContext().getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public List<Account> accounts() {
        List<Account> list = new ArrayList<>();
        String raw = sp.getString(K_ACCOUNTS, "[]");
        try {
            JSONArray arr = new JSONArray(raw);
            for (int i = 0; i < arr.length(); i++) {
                list.add(Account.fromJson(arr.getJSONObject(i)));
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    public Account get(String id) {
        for (Account a : accounts()) if (a.id.equals(id)) return a;
        return null;
    }

    public void save(Account acc) {
        List<Account> list = accounts();
        boolean replaced = false;
        for (int i = 0; i < list.size(); i++) {
            Account old = list.get(i);
            if (old.id.equals(acc.id)) {
                list.set(i, acc);
                replaced = true;
                break;
            }
            // 同一个协议、同一个 userId、同一个服务器就是同一个账号。
            // 再登录一次只能更新令牌，绝不能再加一条“看起来是两个人”的重复账号。
            if (sameIdentity(old, acc)) {
                acc.id = old.id;
                if (acc.cryptoPass == null || acc.cryptoPass.isEmpty()) acc.cryptoPass = old.cryptoPass;
                if (acc.deviceId == null || acc.deviceId.isEmpty()) acc.deviceId = old.deviceId;
                list.set(i, acc);
                replaced = true;
                break;
            }
        }
        if (!replaced) list.add(acc);
        write(list);
    }

    private static boolean sameIdentity(Account a, Account b) {
        if (a == null || b == null) return false;
        if (a.protocol == null || !a.protocol.equals(b.protocol)) return false;
        String au = a.userId == null ? "" : a.userId.trim();
        String bu = b.userId == null ? "" : b.userId.trim();
        if (!au.equalsIgnoreCase(bu)) return false;
        String as = normHost(a);
        String bs = normHost(b);
        return !as.isEmpty() && as.equalsIgnoreCase(bs);
    }

    private static String normHost(Account a) {
        String s = a.server == null ? "" : a.server.trim();
        s = s.replaceFirst("^https?://", "");
        int slash = s.indexOf('/');
        if (slash > 0) s = s.substring(0, slash);
        return s;
    }

    public void remove(String id) {
        List<Account> list = accounts();
        list.removeIf(a -> a.id.equals(id));
        write(list);
        if (id.equals(currentId())) setCurrent(list.isEmpty() ? "" : list.get(0).id);
    }

    private void write(List<Account> list) {
        JSONArray arr = new JSONArray();
        for (Account a : list) arr.put(a.toJson());
        sp.edit().putString(K_ACCOUNTS, arr.toString()).apply();
    }

    public String currentId() {
        return sp.getString(K_CURRENT, "");
    }

    public void setCurrent(String id) {
        sp.edit().putString(K_CURRENT, id).apply();
    }

    public Account current() {
        String id = currentId();
        if (id.isEmpty()) {
            List<Account> all = accounts();
            return all.isEmpty() ? null : all.get(0);
        }
        Account a = get(id);
        if (a == null) {
            List<Account> all = accounts();
            return all.isEmpty() ? null : all.get(0);
        }
        return a;
    }

    public boolean styleCustom() {
        return "custom".equals(sp.getString(S_STYLE, "custom"));
    }

    public void setStyleCustom(boolean custom) {
        sp.edit().putString(S_STYLE, custom ? "custom" : "native").apply();
    }

    public boolean notifyEnabled() {
        return sp.getBoolean(S_NOTIFY, true);
    }

    public void setNotifyEnabled(boolean v) {
        sp.edit().putBoolean(S_NOTIFY, v).apply();
    }

    public boolean sendReadReceipts() {
        return sp.getBoolean(S_READ_RECEIPT, true);
    }

    public void setSendReadReceipts(boolean v) {
        sp.edit().putBoolean(S_READ_RECEIPT, v).apply();
    }

    public boolean sendTyping() {
        return sp.getBoolean(S_SHOW_TYPING, true);
    }

    public void setSendTyping(boolean v) {
        sp.edit().putBoolean(S_SHOW_TYPING, v).apply();
    }

    public boolean sendOnEnter() {
        return sp.getBoolean(S_SEND_ON_ENTER, false);
    }

    public void setSendOnEnter(boolean v) {
        sp.edit().putBoolean(S_SEND_ON_ENTER, v).apply();
    }
}
