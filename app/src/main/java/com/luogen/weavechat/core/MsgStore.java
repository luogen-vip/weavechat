package com.luogen.weavechat.core;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/** 本地消息与会话存储，保证 App 被清后台/重启后聊天记录还在。 */
public class MsgStore extends SQLiteOpenHelper {
    private static final String NAME = "weavechat.db";
    private static final int VERSION = 2;
    private static MsgStore instance;

    public static synchronized MsgStore get(Context ctx) {
        if (instance == null) instance = new MsgStore(ctx.getApplicationContext());
        return instance;
    }

    private MsgStore(Context ctx) {
        super(ctx, NAME, null, VERSION);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        // 同步线程在写消息时，界面线程还要读会话/消息；WAL 让读写不互相堵死。
        try {
            db.enableWriteAheadLogging();
            // 去掉全局 synchronized 后，写写之间只让 SQLite 自己排队；给它一点等待时间，
            // 避免同步线程和界面线程同时写时直接抛 SQLITE_BUSY。
            db.execSQL("PRAGMA busy_timeout=3000");
        } catch (Exception ignored) {
        }
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE sessions(" +
                "account_id TEXT NOT NULL, peer_id TEXT NOT NULL, kind TEXT, name TEXT, avatar TEXT," +
                " last_ts INTEGER DEFAULT 0, last_text TEXT, unread INTEGER DEFAULT 0, presence TEXT," +
                " peer_read_ts INTEGER DEFAULT 0, extra TEXT, joined INTEGER DEFAULT 1," +
                " PRIMARY KEY(account_id, peer_id))");
        db.execSQL("CREATE TABLE messages(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, account_id TEXT, peer_id TEXT, msg_id TEXT," +
                " local_id TEXT, sender_id TEXT, sender_name TEXT, body TEXT, ts INTEGER, outgoing INTEGER," +
                " kind TEXT, media_url TEXT, local_path TEXT, media_size INTEGER, state TEXT, read_by_peer INTEGER," +
                " reply_to TEXT, reply_sender TEXT, reply_body TEXT, reply_kind TEXT, reply_media TEXT)");
        db.execSQL("CREATE INDEX idx_msg ON messages(account_id, peer_id, ts)");
        db.execSQL("CREATE UNIQUE INDEX idx_msg_id ON messages(account_id, msg_id) WHERE msg_id <> ''");
        createReceipts(db);
    }

    private static void createReceipts(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE IF NOT EXISTS read_receipts(" +
                "account_id TEXT NOT NULL, peer_id TEXT NOT NULL, event_id TEXT NOT NULL," +
                " user_id TEXT NOT NULL, ts INTEGER DEFAULT 0," +
                " PRIMARY KEY(account_id, event_id, user_id))");
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_receipt_peer ON read_receipts(account_id, peer_id)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE messages ADD COLUMN reply_to TEXT");
            db.execSQL("ALTER TABLE messages ADD COLUMN reply_sender TEXT");
            db.execSQL("ALTER TABLE messages ADD COLUMN reply_body TEXT");
            db.execSQL("ALTER TABLE messages ADD COLUMN reply_kind TEXT");
            db.execSQL("ALTER TABLE messages ADD COLUMN reply_media TEXT");
            createReceipts(db);
        }
    }

    // ---------------- sessions ----------------

    public void upsertSession(Session s) {
        SQLiteDatabase db = getWritableDatabase();
        ContentValues v = new ContentValues();
        v.put("account_id", s.accountId);
        v.put("peer_id", s.peerId);
        v.put("kind", s.kind);
        v.put("name", s.name == null ? "" : s.name);
        v.put("avatar", s.avatar == null ? "" : s.avatar);
        v.put("last_ts", s.lastTs);
        v.put("last_text", s.lastText == null ? "" : s.lastText);
        v.put("unread", s.unread);
        v.put("presence", s.presence == null ? "" : s.presence);
        v.put("peer_read_ts", s.peerReadTs);
        v.put("extra", s.extra == null ? "" : s.extra);
        v.put("joined", s.joined ? 1 : 0);
        db.insertWithOnConflict("sessions", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    public void touchSession(String accountId, String peerId, String lastText, long ts, boolean incUnread) {
        SQLiteDatabase db = getWritableDatabase();
        if (incUnread) {
            db.execSQL("UPDATE sessions SET last_ts=?, last_text=?, unread=unread+1 WHERE account_id=? AND peer_id=?",
                    new Object[]{ts, lastText, accountId, peerId});
        } else {
            db.execSQL("UPDATE sessions SET last_ts=?, last_text=? WHERE account_id=? AND peer_id=?",
                    new Object[]{ts, lastText, accountId, peerId});
        }
    }

    public Session session(String accountId, String peerId) {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT * FROM sessions WHERE account_id=? AND peer_id=?", new String[]{accountId, peerId});
        try {
            return c.moveToFirst() ? readSession(c) : null;
        } finally {
            c.close();
        }
    }

    public List<Session> sessions(String accountId) {
        List<Session> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT * FROM sessions WHERE account_id=? ORDER BY last_ts DESC", new String[]{accountId});
        try {
            while (c.moveToNext()) out.add(readSession(c));
        } finally {
            c.close();
        }
        return out;
    }

    private Session readSession(Cursor c) {
        Session s = new Session();
        s.accountId = str(c, "account_id");
        s.peerId = str(c, "peer_id");
        s.kind = str(c, "kind");
        s.name = str(c, "name");
        s.avatar = str(c, "avatar");
        s.lastTs = c.getLong(c.getColumnIndexOrThrow("last_ts"));
        s.lastText = str(c, "last_text");
        s.unread = c.getInt(c.getColumnIndexOrThrow("unread"));
        s.presence = str(c, "presence");
        s.peerReadTs = c.getLong(c.getColumnIndexOrThrow("peer_read_ts"));
        s.extra = str(c, "extra");
        s.joined = c.getInt(c.getColumnIndexOrThrow("joined")) == 1;
        return s;
    }

    /** 拿到房间密钥后，把之前“无法解密”的占位消息删掉，重新拉历史填真内容。 */
    public void deleteUndecryptable(String accountId, String peerId) {
        getWritableDatabase().execSQL(
                "DELETE FROM messages WHERE account_id=? AND peer_id=? AND body LIKE '🔒 %'",
                new Object[]{accountId, peerId});
    }

    public void clearUnread(String accountId, String peerId) {
        getWritableDatabase().execSQL("UPDATE sessions SET unread=0 WHERE account_id=? AND peer_id=?",
                new Object[]{accountId, peerId});
    }

    public void setPresence(String accountId, String peerId, String presence) {
        getWritableDatabase().execSQL("UPDATE sessions SET presence=? WHERE account_id=? AND peer_id=?",
                new Object[]{presence, accountId, peerId});
    }

    public void setPeerReadTs(String accountId, String peerId, long ts) {
        getWritableDatabase().execSQL("UPDATE sessions SET peer_read_ts=? WHERE account_id=? AND peer_id=?",
                new Object[]{ts, accountId, peerId});
        getWritableDatabase().execSQL("UPDATE messages SET read_by_peer=1 WHERE account_id=? AND peer_id=? AND outgoing=1 AND ts<=?",
                new Object[]{accountId, peerId, ts});
    }

    public void deleteSession(String accountId, String peerId) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("sessions", "account_id=? AND peer_id=?", new String[]{accountId, peerId});
        db.delete("messages", "account_id=? AND peer_id=?", new String[]{accountId, peerId});
    }

    public int totalUnread(String accountId) {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT SUM(unread) FROM sessions WHERE account_id=?", new String[]{accountId});
        try {
            return c.moveToFirst() ? c.getInt(0) : 0;
        } finally {
            c.close();
        }
    }

    // ---------------- messages ----------------

    public long insert(Msg m) {
        ContentValues v = new ContentValues();
        v.put("account_id", m.accountId);
        v.put("peer_id", m.peerId);
        v.put("msg_id", m.msgId == null ? "" : m.msgId);
        v.put("local_id", m.localId == null ? "" : m.localId);
        v.put("sender_id", m.senderId == null ? "" : m.senderId);
        v.put("sender_name", m.senderName == null ? "" : m.senderName);
        v.put("body", m.body == null ? "" : m.body);
        v.put("ts", m.ts);
        v.put("outgoing", m.outgoing ? 1 : 0);
        v.put("kind", m.kind);
        v.put("media_url", m.mediaUrl == null ? "" : m.mediaUrl);
        v.put("local_path", m.localPath == null ? "" : m.localPath);
        v.put("media_size", m.mediaSize);
        v.put("state", m.state);
        v.put("read_by_peer", m.readByPeer ? 1 : 0);
        v.put("reply_to", m.replyTo == null ? "" : m.replyTo);
        v.put("reply_sender", m.replySender == null ? "" : m.replySender);
        v.put("reply_body", m.replyBody == null ? "" : m.replyBody);
        v.put("reply_kind", m.replyKind == null ? "" : m.replyKind);
        v.put("reply_media", m.replyMedia == null ? "" : m.replyMedia);
        long id = getWritableDatabase().insertWithOnConflict("messages", null, v,
                m.msgId != null && !m.msgId.isEmpty() ? SQLiteDatabase.CONFLICT_IGNORE : SQLiteDatabase.CONFLICT_REPLACE);
        m.id = id;
        return id;
    }

    /** 已经存过同一条服务器消息则返回 true。 */
    public boolean exists(String accountId, String msgId) {
        if (msgId == null || msgId.isEmpty()) return false;
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT 1 FROM messages WHERE account_id=? AND msg_id=? LIMIT 1", new String[]{accountId, msgId});
        try {
            return c.moveToFirst();
        } finally {
            c.close();
        }
    }

    public void updateState(String accountId, String localId, String msgId, String state) {
        getWritableDatabase().execSQL(
                "UPDATE messages SET state=?, msg_id=?, ts=ts WHERE account_id=? AND local_id=?",
                new Object[]{state, msgId == null ? "" : msgId, accountId, localId});
    }

    public void markFailed(String accountId, String localId) {
        getWritableDatabase().execSQL("UPDATE messages SET state='failed' WHERE account_id=? AND local_id=?",
                new Object[]{accountId, localId});
    }

    public void markReadByMsgId(String accountId, String msgId) {
        getWritableDatabase().execSQL("UPDATE messages SET read_by_peer=1 WHERE account_id=? AND msg_id=?",
                new Object[]{accountId, msgId});
    }

    public void markRedacted(String accountId, String msgId) {
        getWritableDatabase().execSQL("UPDATE messages SET kind='notice', body='消息已撤回' WHERE account_id=? AND msg_id=?",
                new Object[]{accountId, msgId});
    }

    public void deleteMessage(String accountId, long id) {
        getWritableDatabase().delete("messages", "account_id=? AND id=?", new String[]{accountId, String.valueOf(id)});
    }

    public List<Msg> messages(String accountId, String peerId, int limit) {
        List<Msg> out = new ArrayList<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT * FROM (SELECT * FROM messages WHERE account_id=? AND peer_id=? ORDER BY ts DESC LIMIT ?) ORDER BY ts ASC",
                new String[]{accountId, peerId, String.valueOf(limit)});
        try {
            while (c.moveToNext()) out.add(readMsg(c));
        } finally {
            c.close();
        }
        return out;
    }

    public Msg lastMessage(String accountId, String peerId) {
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT * FROM messages WHERE account_id=? AND peer_id=? ORDER BY ts DESC LIMIT 1",
                new String[]{accountId, peerId});
        try {
            return c.moveToFirst() ? readMsg(c) : null;
        } finally {
            c.close();
        }
    }

    private Msg readMsg(Cursor c) {
        Msg m = new Msg();
        m.id = c.getLong(c.getColumnIndexOrThrow("id"));
        m.accountId = str(c, "account_id");
        m.peerId = str(c, "peer_id");
        m.msgId = str(c, "msg_id");
        m.localId = str(c, "local_id");
        m.senderId = str(c, "sender_id");
        m.senderName = str(c, "sender_name");
        m.body = str(c, "body");
        m.ts = c.getLong(c.getColumnIndexOrThrow("ts"));
        m.outgoing = c.getInt(c.getColumnIndexOrThrow("outgoing")) == 1;
        m.kind = str(c, "kind");
        m.mediaUrl = str(c, "media_url");
        m.localPath = str(c, "local_path");
        m.mediaSize = c.getLong(c.getColumnIndexOrThrow("media_size"));
        m.state = str(c, "state");
        m.readByPeer = c.getInt(c.getColumnIndexOrThrow("read_by_peer")) == 1;
        m.replyTo = str(c, "reply_to");
        m.replySender = str(c, "reply_sender");
        m.replyBody = str(c, "reply_body");
        m.replyKind = str(c, "reply_kind");
        m.replyMedia = str(c, "reply_media");
        return m;
    }

    private static String str(Cursor c, String col) {
        String s = c.getString(c.getColumnIndexOrThrow(col));
        return s == null ? "" : s;
    }

    // ---------------- 群已读回执 ----------------

    public void addReadReceipt(String accountId, String peerId, String eventId, String userId, long ts) {
        if (eventId == null || eventId.isEmpty() || userId == null || userId.isEmpty()) return;
        ContentValues v = new ContentValues();
        v.put("account_id", accountId);
        v.put("peer_id", peerId);
        v.put("event_id", eventId);
        v.put("user_id", userId);
        v.put("ts", ts);
        getWritableDatabase().insertWithOnConflict("read_receipts", null, v,
                SQLiteDatabase.CONFLICT_REPLACE);
    }

    /** eventId -> 已读用户列表（按时间先后） */
    public java.util.Map<String, java.util.List<String>> readersForPeer(String accountId, String peerId) {
        java.util.Map<String, java.util.List<String>> out = new java.util.HashMap<>();
        Cursor c = getReadableDatabase().rawQuery(
                "SELECT event_id, user_id FROM read_receipts WHERE account_id=? AND peer_id=? ORDER BY ts ASC",
                new String[]{accountId, peerId});
        try {
            while (c.moveToNext()) {
                String eid = c.getString(0);
                java.util.List<String> list = out.get(eid);
                if (list == null) {
                    list = new ArrayList<>();
                    out.put(eid, list);
                }
                String uid = c.getString(1);
                if (!list.contains(uid)) list.add(uid);
            }
        } finally {
            c.close();
        }
        return out;
    }
}
