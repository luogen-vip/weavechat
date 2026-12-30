package com.luogen.weavechat.core

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** 本地消息与会话存储，保证 App 被清后台/重启后聊天记录还在。 */
class MsgStore private constructor(ctx: Context) : SQLiteOpenHelper(ctx, NAME, null, VERSION) {

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        // 同步线程在写消息时，界面线程还要读会话/消息；WAL 让读写不互相堵死。
        try {
            db.enableWriteAheadLogging()
            // 去掉全局 synchronized 后，写写之间只让 SQLite 自己排队；给它一点等待时间，
            // 避免同步线程和界面线程同时写时直接抛 SQLITE_BUSY。
            db.execSQL("PRAGMA busy_timeout=3000")
        } catch (_: Exception) {
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE sessions(" +
                "account_id TEXT NOT NULL, peer_id TEXT NOT NULL, kind TEXT, name TEXT, avatar TEXT," +
                " last_ts INTEGER DEFAULT 0, last_text TEXT, unread INTEGER DEFAULT 0, presence TEXT," +
                " peer_read_ts INTEGER DEFAULT 0, extra TEXT, joined INTEGER DEFAULT 1," +
                " PRIMARY KEY(account_id, peer_id))"
        )
        db.execSQL(
            "CREATE TABLE messages(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, account_id TEXT, peer_id TEXT, msg_id TEXT," +
                " local_id TEXT, sender_id TEXT, sender_name TEXT, body TEXT, ts INTEGER, outgoing INTEGER," +
                " kind TEXT, media_url TEXT, local_path TEXT, media_size INTEGER, state TEXT, read_by_peer INTEGER," +
                " reply_to TEXT, reply_sender TEXT, reply_body TEXT, reply_kind TEXT, reply_media TEXT, extra TEXT)"
        )
        db.execSQL("CREATE INDEX idx_msg ON messages(account_id, peer_id, ts)")
        db.execSQL("CREATE UNIQUE INDEX idx_msg_id ON messages(account_id, msg_id) WHERE msg_id <> ''")
        createReceipts(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE messages ADD COLUMN reply_to TEXT")
            db.execSQL("ALTER TABLE messages ADD COLUMN reply_sender TEXT")
            db.execSQL("ALTER TABLE messages ADD COLUMN reply_body TEXT")
            db.execSQL("ALTER TABLE messages ADD COLUMN reply_kind TEXT")
            db.execSQL("ALTER TABLE messages ADD COLUMN reply_media TEXT")
            createReceipts(db)
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE messages ADD COLUMN extra TEXT")
        }
    }

    // ---------------- sessions ----------------

    fun upsertSession(s: Session) {
        val db = writableDatabase
        val v = ContentValues()
        v.put("account_id", s.accountId)
        v.put("peer_id", s.peerId)
        v.put("kind", s.kind)
        v.put("name", s.name)
        v.put("avatar", s.avatar)
        v.put("last_ts", s.lastTs)
        v.put("last_text", s.lastText)
        v.put("unread", s.unread)
        v.put("presence", s.presence)
        v.put("peer_read_ts", s.peerReadTs)
        v.put("extra", s.extra)
        v.put("joined", if (s.joined) 1 else 0)
        db.insertWithOnConflict("sessions", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun touchSession(accountId: String, peerId: String, lastText: String, ts: Long, incUnread: Boolean) {
        val db = writableDatabase
        if (incUnread) {
            db.execSQL(
                "UPDATE sessions SET last_ts=?, last_text=?, unread=unread+1 WHERE account_id=? AND peer_id=?",
                arrayOf<Any>(ts, lastText, accountId, peerId)
            )
        } else {
            db.execSQL(
                "UPDATE sessions SET last_ts=?, last_text=? WHERE account_id=? AND peer_id=?",
                arrayOf<Any>(ts, lastText, accountId, peerId)
            )
        }
    }

    fun session(accountId: String, peerId: String): Session? {
        val c = readableDatabase.rawQuery(
            "SELECT * FROM sessions WHERE account_id=? AND peer_id=?",
            arrayOf(accountId, peerId)
        )
        try {
            return if (c.moveToFirst()) readSession(c) else null
        } finally {
            c.close()
        }
    }

    fun sessions(accountId: String): MutableList<Session> {
        val out = ArrayList<Session>()
        val c = readableDatabase.rawQuery(
            "SELECT * FROM sessions WHERE account_id=? ORDER BY last_ts DESC",
            arrayOf(accountId)
        )
        try {
            while (c.moveToNext()) out.add(readSession(c))
        } finally {
            c.close()
        }
        return out
    }

    private fun readSession(c: Cursor): Session {
        val s = Session()
        s.accountId = str(c, "account_id")
        s.peerId = str(c, "peer_id")
        s.kind = str(c, "kind")
        s.name = str(c, "name")
        s.avatar = str(c, "avatar")
        s.lastTs = c.getLong(c.getColumnIndexOrThrow("last_ts"))
        s.lastText = str(c, "last_text")
        s.unread = c.getInt(c.getColumnIndexOrThrow("unread"))
        s.presence = str(c, "presence")
        s.peerReadTs = c.getLong(c.getColumnIndexOrThrow("peer_read_ts"))
        s.extra = str(c, "extra")
        s.joined = c.getInt(c.getColumnIndexOrThrow("joined")) == 1
        return s
    }

    /** 拿到房间密钥后，把之前“无法解密”的占位消息删掉，重新拉历史填真内容。 */
    fun deleteUndecryptable(accountId: String, peerId: String) {
        writableDatabase.execSQL(
            // 只删“解密失败”的占位通知；用户自己发的、正文以锁符号开头的正常消息不能误删。
            "DELETE FROM messages WHERE account_id=? AND peer_id=? AND kind='notice' AND body LIKE '🔒 %'",
            arrayOf<Any>(accountId, peerId)
        )
    }

    fun clearUnread(accountId: String, peerId: String) {
        writableDatabase.execSQL(
            "UPDATE sessions SET unread=0 WHERE account_id=? AND peer_id=?",
            arrayOf<Any>(accountId, peerId)
        )
    }

    fun setPresence(accountId: String, peerId: String, presence: String) {
        writableDatabase.execSQL(
            "UPDATE sessions SET presence=? WHERE account_id=? AND peer_id=?",
            arrayOf<Any>(presence, accountId, peerId)
        )
    }

    fun setPeerReadTs(accountId: String, peerId: String, ts: Long) {
        writableDatabase.execSQL(
            "UPDATE sessions SET peer_read_ts=? WHERE account_id=? AND peer_id=?",
            arrayOf<Any>(ts, accountId, peerId)
        )
        writableDatabase.execSQL(
            "UPDATE messages SET read_by_peer=1 WHERE account_id=? AND peer_id=? AND outgoing=1 AND ts<=?",
            arrayOf<Any>(accountId, peerId, ts)
        )
    }

    fun deleteMessages(accountId: String, peerId: String) {
        writableDatabase.delete("messages", "account_id=? AND peer_id=?", arrayOf(accountId, peerId))
    }

    fun deleteSession(accountId: String, peerId: String) {
        val db = writableDatabase
        db.delete("sessions", "account_id=? AND peer_id=?", arrayOf(accountId, peerId))
        db.delete("messages", "account_id=? AND peer_id=?", arrayOf(accountId, peerId))
        db.delete("read_receipts", "account_id=? AND peer_id=?", arrayOf(accountId, peerId))
    }

    fun totalUnread(accountId: String): Int {
        val c = readableDatabase.rawQuery(
            "SELECT SUM(unread) FROM sessions WHERE account_id=?",
            arrayOf(accountId)
        )
        try {
            return if (c.moveToFirst()) c.getInt(0) else 0
        } finally {
            c.close()
        }
    }

    // ---------------- messages ----------------

    fun insert(m: Msg): Long {
        val v = ContentValues()
        v.put("account_id", m.accountId)
        v.put("peer_id", m.peerId)
        v.put("msg_id", m.msgId)
        v.put("local_id", m.localId)
        v.put("sender_id", m.senderId)
        v.put("sender_name", m.senderName)
        v.put("body", m.body)
        v.put("ts", m.ts)
        v.put("outgoing", if (m.outgoing) 1 else 0)
        v.put("kind", m.kind)
        v.put("media_url", m.mediaUrl)
        v.put("local_path", m.localPath)
        v.put("media_size", m.mediaSize)
        v.put("state", m.state)
        v.put("read_by_peer", if (m.readByPeer) 1 else 0)
        v.put("reply_to", m.replyTo)
        v.put("reply_sender", m.replySender)
        v.put("reply_body", m.replyBody)
        v.put("reply_kind", m.replyKind)
        v.put("reply_media", m.replyMedia)
        v.put("extra", m.extra)
        val id = writableDatabase.insertWithOnConflict(
            "messages", null, v,
            if (m.msgId.isNotEmpty()) SQLiteDatabase.CONFLICT_IGNORE else SQLiteDatabase.CONFLICT_REPLACE
        )
        m.id = id
        return id
    }

    /** 已经存过同一条服务器消息则返回 true。 */
    fun exists(accountId: String, msgId: String): Boolean {
        if (msgId.isEmpty()) return false
        val c = readableDatabase.rawQuery(
            "SELECT 1 FROM messages WHERE account_id=? AND msg_id=? LIMIT 1",
            arrayOf(accountId, msgId)
        )
        try {
            return c.moveToFirst()
        } finally {
            c.close()
        }
    }

    /** 更新一条消息的附加数据（投票结果、表情回应、编辑标记等）。 */
    fun updateExtra(accountId: String, msgId: String, extra: String) {
        writableDatabase.execSQL(
            "UPDATE messages SET extra=? WHERE account_id=? AND msg_id=?",
            arrayOf<Any>(extra, accountId, msgId)
        )
    }

    /** 编辑消息：把服务器上的替换内容写回原消息。 */
    fun updateBody(accountId: String, msgId: String, body: String, extra: String) {
        writableDatabase.execSQL(
            "UPDATE messages SET body=?, extra=? WHERE account_id=? AND msg_id=?",
            arrayOf<Any>(body, extra, accountId, msgId)
        )
    }

    fun updateState(accountId: String, localId: String, msgId: String, state: String) {
        writableDatabase.execSQL(
            "UPDATE messages SET state=?, msg_id=?, ts=ts WHERE account_id=? AND local_id=?",
            arrayOf<Any>(state, msgId, accountId, localId)
        )
    }

    fun markFailed(accountId: String, localId: String) {
        writableDatabase.execSQL(
            "UPDATE messages SET state='failed' WHERE account_id=? AND local_id=?",
            arrayOf<Any>(accountId, localId)
        )
    }

    fun markReadByMsgId(accountId: String, msgId: String) {
        writableDatabase.execSQL(
            "UPDATE messages SET read_by_peer=1 WHERE account_id=? AND msg_id=?",
            arrayOf<Any>(accountId, msgId)
        )
    }

    fun markRedacted(accountId: String, msgId: String) {
        writableDatabase.execSQL(
            "UPDATE messages SET kind='notice', body='消息已撤回' WHERE account_id=? AND msg_id=?",
            arrayOf<Any>(accountId, msgId)
        )
    }

    fun deleteMessage(accountId: String, id: Long) {
        writableDatabase.delete("messages", "account_id=? AND id=?", arrayOf(accountId, id.toString()))
    }

    fun messages(accountId: String, peerId: String, limit: Int): MutableList<Msg> {
        val out = ArrayList<Msg>()
        val c = readableDatabase.rawQuery(
            "SELECT * FROM (SELECT * FROM messages WHERE account_id=? AND peer_id=? ORDER BY ts DESC LIMIT ?) ORDER BY ts ASC",
            arrayOf(accountId, peerId, limit.toString())
        )
        try {
            while (c.moveToNext()) out.add(readMsg(c))
        } finally {
            c.close()
        }
        return out
    }

    /**
     * 找一条还没拿到 event_id 的本机外发消息，用于把服务器同步回来的“自己发的消息”
     * 绑定到本地那条记录上，避免多端同步时出现两条一样的消息。
     * 回复消息的服务器正文会带引用前缀，所以用包含关系而不是全等。
     */
    fun findOutgoingEcho(accountId: String, peerId: String, body: String, ts: Long): Msg? {
        val text = if (body.isEmpty()) "" else body
        val c = readableDatabase.rawQuery(
            "SELECT * FROM messages WHERE account_id=? AND peer_id=? AND outgoing=1" +
                " AND (msg_id IS NULL OR msg_id='') AND ABS(ts-?)<=180000" +
                " AND (?='' OR instr(?, body)>0 OR instr(body, ?)>0)" +
                " ORDER BY ABS(ts-?) LIMIT 1",
            arrayOf(accountId, peerId, ts.toString(), text, text, text, ts.toString())
        )
        try {
            return if (c.moveToFirst()) readMsg(c) else null
        } finally {
            c.close()
        }
    }

    fun byMsgId(accountId: String, msgId: String): Msg? {
        if (msgId.isEmpty()) return null
        val c = readableDatabase.rawQuery(
            "SELECT * FROM messages WHERE account_id=? AND msg_id=? LIMIT 1",
            arrayOf(accountId, msgId)
        )
        try {
            return if (c.moveToFirst()) readMsg(c) else null
        } finally {
            c.close()
        }
    }

    fun lastMessage(accountId: String, peerId: String): Msg? {
        val c = readableDatabase.rawQuery(
            "SELECT * FROM messages WHERE account_id=? AND peer_id=? ORDER BY ts DESC LIMIT 1",
            arrayOf(accountId, peerId)
        )
        try {
            return if (c.moveToFirst()) readMsg(c) else null
        } finally {
            c.close()
        }
    }

    private fun readMsg(c: Cursor): Msg {
        val m = Msg()
        m.id = c.getLong(c.getColumnIndexOrThrow("id"))
        m.accountId = str(c, "account_id")
        m.peerId = str(c, "peer_id")
        m.msgId = str(c, "msg_id")
        m.localId = str(c, "local_id")
        m.senderId = str(c, "sender_id")
        m.senderName = str(c, "sender_name")
        m.body = str(c, "body")
        m.ts = c.getLong(c.getColumnIndexOrThrow("ts"))
        m.outgoing = c.getInt(c.getColumnIndexOrThrow("outgoing")) == 1
        m.kind = str(c, "kind")
        m.mediaUrl = str(c, "media_url")
        m.localPath = str(c, "local_path")
        m.mediaSize = c.getLong(c.getColumnIndexOrThrow("media_size"))
        m.state = str(c, "state")
        m.readByPeer = c.getInt(c.getColumnIndexOrThrow("read_by_peer")) == 1
        m.replyTo = str(c, "reply_to")
        m.replySender = str(c, "reply_sender")
        m.replyBody = str(c, "reply_body")
        m.replyKind = str(c, "reply_kind")
        m.replyMedia = str(c, "reply_media")
        m.extra = str(c, "extra")
        return m
    }

    // ---------------- 群已读回执 ----------------

    fun addReadReceipt(accountId: String, peerId: String, eventId: String, userId: String, ts: Long) {
        if (eventId.isEmpty() || userId.isEmpty()) return
        val v = ContentValues()
        v.put("account_id", accountId)
        v.put("peer_id", peerId)
        v.put("event_id", eventId)
        v.put("user_id", userId)
        v.put("ts", ts)
        writableDatabase.insertWithOnConflict("read_receipts", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** eventId -> 已读用户列表（按时间先后） */
    fun readersForPeer(accountId: String, peerId: String): Map<String, MutableList<String>> {
        val out = HashMap<String, MutableList<String>>()
        val c = readableDatabase.rawQuery(
            "SELECT event_id, user_id FROM read_receipts WHERE account_id=? AND peer_id=? ORDER BY ts ASC",
            arrayOf(accountId, peerId)
        )
        try {
            while (c.moveToNext()) {
                val eid = c.getString(0)
                val list = out.getOrPut(eid) { ArrayList() }
                val uid = c.getString(1)
                if (!list.contains(uid)) list.add(uid)
            }
        } finally {
            c.close()
        }
        return out
    }

    companion object {
        private const val NAME = "weavechat.db"
        private const val VERSION = 3

        @Volatile
        private var instance: MsgStore? = null

        @JvmStatic
        @Synchronized
        fun get(ctx: Context): MsgStore {
            var i = instance
            if (i == null) {
                i = MsgStore(ctx.applicationContext)
                instance = i
            }
            return i
        }

        private fun createReceipts(db: SQLiteDatabase) {
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS read_receipts(" +
                    "account_id TEXT NOT NULL, peer_id TEXT NOT NULL, event_id TEXT NOT NULL," +
                    " user_id TEXT NOT NULL, ts INTEGER DEFAULT 0," +
                    " PRIMARY KEY(account_id, event_id, user_id))"
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_receipt_peer ON read_receipts(account_id, peer_id)")
        }

        private fun str(c: Cursor, col: String): String =
            c.getString(c.getColumnIndexOrThrow(col)) ?: ""
    }
}
