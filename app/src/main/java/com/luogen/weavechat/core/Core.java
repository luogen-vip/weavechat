package com.luogen.weavechat.core;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.net.Uri;
import android.os.Build;
import android.os.PowerManager;

import com.luogen.weavechat.App;
import com.luogen.weavechat.proto.ChatBackend;
import com.luogen.weavechat.proto.MatrixBackend;
import com.luogen.weavechat.proto.XmppBackend;
import com.luogen.weavechat.ui4.ThreadActivity;
import com.luogen.weavechat.ui4.InboxActivity;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/** 应用内核：持有所有账号的连接、写库、派发界面回调与通知。 */
public class Core {
    public static final int ST_OFFLINE = 0, ST_CONNECTING = 1, ST_ONLINE = 2, ST_ERROR = 3;

    public interface Listener {
        void onSessionsChanged();

        void onMessagesChanged(String accountId, String peerId);

        void onConnectionChanged(String accountId, int state, String detail);

        void onTyping(String accountId, String peerId, boolean typing);

        default void onTypingUsers(String accountId, String peerId, java.util.List<String> users) {
        }
    }

    private static Core instance;

    public static synchronized Core get(Context ctx) {
        Context appCtx = ctx.getApplicationContext();
        if (instance == null || instance.app != appCtx) instance = new Core(appCtx);
        return instance;
    }

    private final Context app;
    public final AccountStore accounts;
    public final MsgStore db;
    private final Map<String, ChatBackend> backends = new ConcurrentHashMap<>();
    private final Map<String, Integer> states = new ConcurrentHashMap<>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<>();
    public volatile String openPeer = null;      // 当前正在看的会话（用于免打扰判断）
    private long lastNotifyTs = 0;

    private Core(Context ctx) {
        app = ctx;
        accounts = new AccountStore(ctx);
        db = MsgStore.get(ctx);
    }

    public void addListener(Listener l) {
        if (!listeners.contains(l)) listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    // ---------------- 连接管理 ----------------

    public ChatBackend backend(String accountId) {
        return backends.get(accountId);
    }

    public ChatBackend ensureBackend(Account a) {
        ChatBackend b = backends.get(a.id);
        if (b == null) {
            b = a.isMatrix() ? new MatrixBackend(app, this, a) : new XmppBackend(app, this, a);
            backends.put(a.id, b);
        }
        return b;
    }

    public void connectAll() {
        for (Account a : accounts.accounts()) {
            if (a.autoConnect) connect(a);
        }
    }

    public void connect(Account a) {
        ensureBackend(a).connect();
    }

    public void disconnect(String accountId) {
        ChatBackend b = backends.get(accountId);
        if (b != null) b.disconnect();
    }

    public void logout(Account a) {
        ChatBackend b = backends.remove(a.id);
        if (b != null) {
            try {
                b.logout();
            } catch (Exception ignored) {
            }
        }
    }

    public int stateOf(String accountId) {
        Integer i = states.get(accountId);
        return i == null ? ST_OFFLINE : i;
    }

    public void setState(String accountId, int st, String detail) {
        states.put(accountId, st);
        for (Listener l : listeners) l.onConnectionChanged(accountId, st, detail);
    }

    // ---------------- 收发 ----------------

    public Session ensureSession(String accountId, String peerId, String name, String kind) {
        Session s = db.session(accountId, peerId);
        if (s == null) {
            s = new Session();
            s.accountId = accountId;
            s.peerId = peerId;
            s.kind = kind == null ? "dm" : kind;
            s.name = name == null ? peerId : name;
            db.upsertSession(s);
        } else if (name != null && !name.isEmpty() && !name.equals(s.name) && !s.isGroup()) {
            s.name = name;
            db.upsertSession(s);
        }
        return s;
    }

    public Msg sendText(Account a, Session s, String text) {
        Msg m = new Msg();
        m.accountId = a.id;
        m.peerId = s.peerId;
        m.body = text;
        m.ts = System.currentTimeMillis();
        m.outgoing = true;
        m.kind = "text";
        m.state = "sending";
        m.senderId = a.userId;
        m.senderName = a.displayName == null || a.displayName.isEmpty() ? a.shortName() : a.displayName;
        m.localId = "L" + m.ts + "_" + (int) (Math.random() * 10000);
        db.insert(m);
        db.touchSession(a.id, s.peerId, text, m.ts, false);
        for (Listener l : listeners) l.onMessagesChanged(a.id, s.peerId);
        ensureBackend(a).sendText(s, text, m);
        return m;
    }

    /** 回复一条消息：本地先插入引用摘要，发送时由后端带上 in_reply_to。 */
    public Msg sendReply(Account a, Session s, String text, Msg target) {
        Msg m = new Msg();
        m.accountId = a.id;
        m.peerId = s.peerId;
        m.body = text;
        m.ts = System.currentTimeMillis();
        m.outgoing = true;
        m.kind = "text";
        m.state = "sending";
        m.senderId = a.userId;
        m.senderName = a.displayName == null || a.displayName.isEmpty() ? a.shortName() : a.displayName;
        m.localId = "L" + m.ts + "_" + (int) (Math.random() * 10000);
        if (target != null) {
            m.replyTo = !android.text.TextUtils.isEmpty(target.msgId) ? target.msgId : target.localId;
            m.replySender = android.text.TextUtils.isEmpty(target.senderName) ? target.senderId : target.senderName;
            m.replyBody = target.body == null ? "" : target.body;
            m.replyKind = target.kind == null ? "text" : target.kind;
            m.replyMedia = target.mediaUrl == null ? "" : target.mediaUrl;
        }
        db.insert(m);
        db.touchSession(a.id, s.peerId, text, m.ts, false);
        for (Listener l : listeners) l.onMessagesChanged(a.id, s.peerId);
        ensureBackend(a).sendText(s, text, m);
        return m;
    }

    public Msg sendImage(Account a, Session s, Uri uri, String mime) {
        Msg m = new Msg();
        m.accountId = a.id;
        m.peerId = s.peerId;
        m.body = "图片";
        m.kind = "image";
        m.ts = System.currentTimeMillis();
        m.outgoing = true;
        m.state = "sending";
        m.senderId = a.userId;
        m.senderName = a.displayName == null || a.displayName.isEmpty() ? a.shortName() : a.displayName;
        m.localPath = uri.toString();
        m.mediaUrl = uri.toString();
        m.localId = "L" + m.ts + "_" + (int) (Math.random() * 10000);
        db.insert(m);
        db.touchSession(a.id, s.peerId, "[图片]", m.ts, false);
        for (Listener l : listeners) l.onMessagesChanged(a.id, s.peerId);
        ensureBackend(a).sendImage(s, new File(uri.getPath()), m);
        return m;
    }

    public Msg sendFile(Account a, Session s, Uri uri, String name) {
        Msg m = new Msg();
        m.accountId = a.id;
        m.peerId = s.peerId;
        m.body = name;
        m.kind = "file";
        m.ts = System.currentTimeMillis();
        m.outgoing = true;
        m.state = "sending";
        m.senderId = a.userId;
        m.senderName = a.displayName == null || a.displayName.isEmpty() ? a.shortName() : a.displayName;
        m.localPath = uri.toString();
        m.mediaUrl = uri.toString();
        m.localId = "L" + m.ts + "_" + (int) (Math.random() * 10000);
        db.insert(m);
        db.touchSession(a.id, s.peerId, "📎 " + name, m.ts, false);
        for (Listener l : listeners) l.onMessagesChanged(a.id, s.peerId);
        ensureBackend(a).sendFile(s, new File(uri.getPath()), m);
        return m;
    }

    /** 后端收到消息后统一走这里：入库、更新会话、通知界面。 */
    public Msg onIncoming(String accountId, String peerId, Msg m, String sessionName, String sessionKind, boolean incUnread) {
        if (m.msgId != null && !m.msgId.isEmpty() && db.exists(accountId, m.msgId)) return null;
        // 自己发出去的消息被服务器回显时，绝不能当“别人发来的”消息再入库/通知一次
        Account self = accounts.get(accountId);
        if (self != null && (m.outgoing || (self.userId != null && self.userId.equals(m.senderId)))) {
            m.outgoing = true;
            incUnread = false;
        }
        Session s = ensureSession(accountId, peerId, sessionName, sessionKind);
        db.insert(m);
        String preview = previewOf(m);
        db.touchSession(accountId, peerId, preview, m.ts, incUnread);
        for (Listener l : listeners) l.onMessagesChanged(accountId, peerId);
        for (Listener l : listeners) l.onSessionsChanged();
        if (incUnread && !peerId.equals(openPeer)) notifyMessage(accountId, s, m, preview);
        return m;
    }

    public static String previewOf(Msg m) {
        if ("image".equals(m.kind)) return "[图片]";
        if ("notice".equals(m.kind)) return m.body;
        return m.body == null ? "" : m.body;
    }

    public void refreshSessions() {
        for (Listener l : listeners) l.onSessionsChanged();
    }

    public void dispatchTyping(String accountId, String peerId, boolean typing) {
        for (Listener l : listeners) l.onTyping(accountId, peerId, typing);
    }

    public void dispatchTypingUsers(String accountId, String peerId, java.util.List<String> users) {
        for (Listener l : listeners) l.onTypingUsers(accountId, peerId, users);
    }

    public Context context() {
        return app;
    }

    public void dispatchMessages(String accountId, String peerId) {
        for (Listener l : listeners) l.onMessagesChanged(accountId, peerId);
    }

    public void toast(String text) {
        for (Listener l : listeners) l.onConnectionChanged(null, -1, text);
    }

    // ---------------- 通知 ----------------

    private void notifyMessage(String accountId, Session s, Msg m, String preview) {
        if (!accounts.notifyEnabled()) return;
        long now = System.currentTimeMillis();
        if (now - lastNotifyTs < 700) return;   // 防轰炸
        lastNotifyTs = now;
        NotificationManager nm = (NotificationManager) app.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        NotificationChannel ch = new NotificationChannel("msg", "新消息", NotificationManager.IMPORTANCE_HIGH);
        ch.setShowBadge(true);
        ch.enableVibration(true);
        nm.createNotificationChannel(ch);

        Intent it = new Intent(app, ThreadActivity.class);
        it.putExtra("account", accountId);
        it.putExtra("peer", s.peerId);
        it.putExtra("name", s.name);
        it.putExtra("kind", s.kind);
        it.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pi = PendingIntent.getActivity(app, (accountId + s.peerId).hashCode(), it,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification.Builder b = Build.VERSION.SDK_INT >= 26
                ? new Notification.Builder(app, "msg") : new Notification.Builder(app);
        b.setSmallIcon(com.luogen.weavechat.R.drawable.ic_notification)
                .setContentTitle(s.name)
                .setContentText(preview.length() > 120 ? preview.substring(0, 120) + "…" : preview)
                .setAutoCancel(true)
                .setContentIntent(pi)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setPriority(Notification.PRIORITY_HIGH);
        Bitmap avatar = s.avatar != null && !s.avatar.isEmpty() ? null : null;
        if (avatar != null) b.setLargeIcon(avatar);
        try {
            nm.notify((accountId + s.peerId).hashCode(), b.build());
        } catch (SecurityException ignored) {
        }
    }

    public Bitmap letterAvatar(String name, int size, int color) {
        Bitmap bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(bmp);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setColor(color);
        c.drawCircle(size / 2f, size / 2f, size / 2f, p);
        p.setColor(Color.WHITE);
        p.setTextSize(size * 0.42f);
        p.setTextAlign(Paint.Align.CENTER);
        String letter = name == null || name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase();
        Rect r = new Rect();
        p.getTextBounds(letter, 0, letter.length(), r);
        c.drawText(letter, size / 2f, size / 2f - r.exactCenterY(), p);
        return bmp;
    }

    public boolean ignoringBattery() {
        try {
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            return pm != null && pm.isIgnoringBatteryOptimizations(app.getPackageName());
        } catch (Exception e) {
            return false;
        }
    }

    public void requestIgnoreBattery() {
        try {
            PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
            if (pm != null && !pm.isIgnoringBatteryOptimizations(app.getPackageName())) {
                Intent i = new Intent(android.provider.Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS);
                i.setData(Uri.parse("package:" + app.getPackageName()));
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                app.startActivity(i);
            }
        } catch (Exception ignored) {
        }
    }

    public List<Session> sessionsOf(String accountId) {
        return db.sessions(accountId);
    }

    public List<Account> allAccounts() {
        return new ArrayList<>(accounts.accounts());
    }
}
