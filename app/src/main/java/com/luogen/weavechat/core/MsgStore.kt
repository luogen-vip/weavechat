package com.luogen.weavechat.core

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/** 本地消息与会话存储，保证 App 被清后台/重启后聊天记录还在。 */
class MsgStore private constructor(ctx: Context) : SQLiteOpenHelper(ctx, NAME, null, VERSION) {
    private val receiptWrites = HashMap<String, Int>()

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
                " last_ts INTEGER DEFAULT 0, last_text TEXT, unread INTEGER DEFAULT 0, presence TEXT, status TEXT," +
                " peer_read_ts INTEGER DEFAULT 0, extra TEXT, joined INTEGER DEFAULT 1," +
                " peer2_id TEXT, peer2_name TEXT, peer2_avatar TEXT," +
                " PRIMARY KEY(account_id, peer_id))"
        )
        db.execSQL(
            "CREATE TABLE messages(" +
                "id INTEGER PRIMARY KEY AUTOINCREMENT, account_id TEXT, peer_id TEXT, msg_id TEXT," +
                " local_id TEXT, sender_id TEXT, sender_name TEXT, body TEXT, ts INTEGER, outgoing INTEGER," +
                " kind TEXT, media_url TEXT, local_path TEXT, media_size INTEGER, state TEXT, read_by_peer INTEGER, delivered INTEGER," +
                " reply_to TEXT, reply_sender TEXT, reply_body TEXT, reply_kind TEXT, reply_media TEXT, extra TEXT)"
        )
        createLive(db)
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
        if (oldVersion < 4) {
            try { db.execSQL("ALTER TABLE sessions ADD COLUMN status TEXT") } catch (_: Exception) {}
            createLive(db)
        }
        if (oldVersion < 5) {
            try { db.execSQL("ALTER TABLE messages ADD COLUMN delivered INTEGER DEFAULT 0") } catch (_: Exception) {}
        }
        if (oldVersion < 6) {
            try { db.execSQL("ALTER TABLE sessions ADD COLUMN peer2_id TEXT") } catch (_: Exception) {}
            try { db.execSQL("ALTER TABLE sessions ADD COLUMN peer2_name TEXT") } catch (_: Exception) {}
            try { db.execSQL("ALTER TABLE sessions ADD COLUMN peer2_avatar TEXT") } catch (_: Exception) {}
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
        v.put("status", s.status)
        v.put("peer_read_ts", s.peerReadTs)
        v.put("extra", s.extra)
        v.put("joined", if (s.joined) 1 else 0)
        v.put("peer2_id", s.peer2Id)
        v.put("peer2_name", s.peer2Name)
        v.put("peer2_avatar", s.peer2Avatar)
        db.insertWithOnConflict("sessions", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    /** 会话 extra 里加一个 newdm 标记，不改表结构；打开会话后清掉。 */
    fun markNewDm(accountId: String, peerId: String) {
        try {
            writableDatabase.execSQL(
                "UPDATE sessions SET extra = CASE WHEN extra IS NULL OR extra='' THEN 'newdm:1' " +
                    "WHEN extra LIKE '%newdm:1%' THEN extra ELSE extra || ',newdm:1' END " +
                    "WHERE account_id=? AND peer_id=?",
                arrayOf<Any>(accountId, peerId)
            )
        } catch (_: Exception) {
        }
    }

    fun clearNewDm(accountId: String, peerId: String) {
        try {
            writableDatabase.execSQL(
                "UPDATE sessions SET extra = replace(replace(replace(extra,'newdm:1,',''),',newdm:1',''),'newdm:1','') " +
                    "WHERE account_id=? AND peer_id=?",
                arrayOf<Any>(accountId, peerId)
            )
        } catch (_: Exception) {
        }
    }

    fun touchSession(accountId: String, peerId: String, lastText: String, ts: Long, incUnread: Boolean) {        val db = writableDatabase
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
        s.status = str(c, "status")
        s.peerReadTs = c.getLong(c.getColumnIndexOrThrow("peer_read_ts"))
        s.extra = str(c, "extra")
        s.joined = c.getInt(c.getColumnIndexOrThrow("joined")) == 1
        s.peer2Id = str(c, "peer2_id")
        s.peer2Name = str(c, "peer2_name")
        s.peer2Avatar = str(c, "peer2_avatar")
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

    fun setPresenceStatus(accountId: String, peerId: String, presence: String, status: String) {
        writableDatabase.execSQL(
            "UPDATE sessions SET presence=?, status=? WHERE account_id=? AND peer_id=?",
            arrayOf<Any>(presence, status, accountId, peerId)
        )
    }

    /** 会话里某个成员的状态：Matrix/XMPP 都按会话+用户保存，重启后仍可显示最后一次已知值。 */
    fun setMemberPresence(accountId: String, peerId: String, userId: String, presence: String, status: String, at: Long) {
        val db = writableDatabase
        val v = ContentValues()
        v.put("account_id", accountId)
        v.put("peer_id", peerId)
        v.put("user_id", userId)
        v.put("presence", presence)
        v.put("status", status)
        v.put("updated_at", at)
        db.insertWithOnConflict("member_presence", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun memberPresence(accountId: String, peerId: String, userId: String): Array<String>? {
        val c = readableDatabase.rawQuery(
            "SELECT presence,status FROM member_presence WHERE account_id=? AND peer_id=? AND user_id=?",
            arrayOf(accountId, peerId, userId)
        )
        try {
            if (c.moveToFirst()) return arrayOf(str(c, "presence"), str(c, "status"))
        } finally {
            c.close()
        }
        return null
    }

    /** 群成员表一次取回，避免成员列表每行查一次 SQLite。 */
    fun memberPresenceMap(accountId: String, peerId: String): HashMap<String, Array<String>> {
        val out = HashMap<String, Array<String>>()
        val c = readableDatabase.rawQuery(
            "SELECT user_id,presence,status FROM member_presence WHERE account_id=? AND peer_id=?",
            arrayOf(accountId, peerId)
        )
        try {
            while (c.moveToNext()) out[str(c, "user_id")] = arrayOf(str(c, "presence"), str(c, "status"))
        } finally {
            c.close()
        }
        return out
    }

    fun setPeerReadTs(accountId: String, peerId: String, ts: Long) {
        writableDatabase.execSQL(
            "UPDATE sessions SET peer_read_ts=? WHERE account_id=? AND peer_id=?",
            arrayOf<Any>(ts, accountId, peerId)
        )
        writableDatabase.execSQL(
            "UPDATE messages SET read_by_peer=1, delivered=1 WHERE account_id=? AND peer_id=? AND outgoing=1 AND ts<=?",
            arrayOf<Any>(accountId, peerId, ts)
        )
    }


    // ---------------- 实时位置 ----------------

    private fun createLive(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS live_locations(" +
                "account_id TEXT NOT NULL, peer_id TEXT NOT NULL, live_id TEXT NOT NULL," +
                " user_id TEXT NOT NULL, user_name TEXT, lat REAL, lon REAL, accuracy REAL," +
                " updated_at INTEGER DEFAULT 0, expires_at INTEGER DEFAULT 0, active INTEGER DEFAULT 1," +
                " PRIMARY KEY(account_id, peer_id, live_id, user_id))"
        )
        db.execSQL("CREATE TABLE IF NOT EXISTS member_presence(" +
            "account_id TEXT NOT NULL, peer_id TEXT NOT NULL, user_id TEXT NOT NULL," +
            " presence TEXT, status TEXT, updated_at INTEGER DEFAULT 0," +
            " PRIMARY KEY(account_id, peer_id, user_id))")
    }

    fun upsertLive(accountId: String, peerId: String, liveId: String, userId: String, userName: String,
                   lat: Double, lon: Double, accuracy: Double, updatedAt: Long, expiresAt: Long, active: Boolean) {
        val v = ContentValues()
        v.put("account_id", accountId); v.put("peer_id", peerId); v.put("live_id", liveId)
        v.put("user_id", userId); v.put("user_name", userName)
        v.put("lat", lat); v.put("lon", lon); v.put("accuracy", accuracy)
        v.put("updated_at", updatedAt); v.put("expires_at", expiresAt)
        v.put("active", if (active) 1 else 0)
        writableDatabase.insertWithOnConflict("live_locations", null, v, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun stopLive(accountId: String, peerId: String, liveId: String, userId: String) {
        writableDatabase.execSQL(
            "UPDATE live_locations SET active=0, updated_at=? WHERE account_id=? AND peer_id=? AND live_id=? AND user_id=?",
            arrayOf<Any>(System.currentTimeMillis(), accountId, peerId, liveId, userId)
        )
    }

    fun liveLocations(accountId: String, peerId: String, activeOnly: Boolean = true): MutableList<LiveLocation> {
        val out = ArrayList<LiveLocation>()
        val where = if (activeOnly) " AND active=1 AND expires_at>?" else ""
        val args = if (activeOnly) arrayOf(accountId, peerId, System.currentTimeMillis().toString())
        else arrayOf(accountId, peerId)
        val c = readableDatabase.rawQuery(
            "SELECT * FROM live_locations WHERE account_id=? AND peer_id=?$where ORDER BY updated_at DESC", args
        )
        try {
            while (c.moveToNext()) {
                val x = LiveLocation()
                x.accountId = str(c, "account_id"); x.peerId = str(c, "peer_id"); x.liveId = str(c, "live_id")
                x.userId = str(c, "user_id"); x.userName = str(c, "user_name")
                x.lat = c.getDouble(c.getColumnIndexOrThrow("lat"))
                x.lon = c.getDouble(c.getColumnIndexOrThrow("lon"))
                x.accuracy = c.getDouble(c.getColumnIndexOrThrow("accuracy"))
                x.updatedAt = c.getLong(c.getColumnIndexOrThrow("updated_at"))
                x.expiresAt = c.getLong(c.getColumnIndexOrThrow("expires_at"))
                x.active = c.getInt(c.getColumnIndexOrThrow("active")) == 1
                out.add(x)
            }
        } finally { c.close() }
        return out
    }

    fun stopAllLive(accountId: String, peerId: String, userId: String) {
        writableDatabase.execSQL(
            "UPDATE live_locations SET active=0, updated_at=? WHERE account_id=? AND peer_id=? AND user_id=?",
            arrayOf<Any>(System.currentTimeMillis(), accountId, peerId, userId)
        )
    }

    fun deleteMessages(accountId: String, peerId: String) {
        writableDatabase.delete("messages", "account_id=? AND peer_id=?", arrayOf(accountId, peerId))
    }

    /** 清空会话内容，同时清掉列表预览和未读数；会话本身保留，仍可继续聊。 */
    fun clearConversation(accountId: String, peerId: String) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("messages", "account_id=? AND peer_id=?", arrayOf(accountId, peerId))
            db.delete("read_receipts", "account_id=? AND peer_id=?", arrayOf(accountId, peerId))
            db.execSQL(
                "UPDATE sessions SET last_ts=0,last_text='',unread=0 WHERE account_id=? AND peer_id=?",
                arrayOf<Any>(accountId, peerId)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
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
        v.put("delivered", if (m.delivered || m.readByPeer) 1 else 0)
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

    /** 按本地数据库 id 更新 extra：本机发出的消息在服务器回执前还没有 msg_id。 */
    fun updateExtraById(accountId: String, id: Long, extra: String) {
        writableDatabase.execSQL(
            "UPDATE messages SET extra=? WHERE account_id=? AND id=?",
            arrayOf<Any>(extra, accountId, id)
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
            "UPDATE messages SET read_by_peer=1, delivered=1 WHERE account_id=? AND msg_id=?",
            arrayOf<Any>(accountId, msgId)
        )
    }

    /** XEP-0184 回执：只代表送达，不能当成已读。 */
    fun markDeliveredByMsgId(accountId: String, msgId: String) {
        writableDatabase.execSQL(
            "UPDATE messages SET delivered=1 WHERE account_id=? AND msg_id=?",
            arrayOf<Any>(accountId, msgId)
        )
    }

    /**
     * 历史里已经入库的 Conversations 英文 OMEMO 回退正文，升级后也要清掉。
     * 这些不是对方真正说的话，留着会让用户以为“每次发消息都自动蹦英文”。
     * 只改正文和样式，不删消息、不动顺序。
     */
    fun sanitizeOmemoFallback(accountId: String) {
        val db = writableDatabase
        val notice = "🔒 对方没能加密这条消息：对方的 OMEMO 设备列表里没有找到本机。请让对方重新打开会话后再发一次。"
        val extra = org.json.JSONObject().put("omemoUnsupported", true).toString()
        db.execSQL(
            "UPDATE messages SET kind='notice', body=?, extra=? WHERE account_id=? AND outgoing=0 AND (" +
                "LOWER(body) LIKE '%omemo encrypted message%' OR body LIKE '%OMEMO 加密消息%') AND (" +
                "LOWER(body) LIKE '%doesn''t seem to support%' OR LOWER(body) LIKE '%does not seem to support%' OR " +
                "body LIKE '%客户端似乎不支持%' OR body LIKE '%客户端不支持%')",
            arrayOf<Any>(notice, extra, accountId)
        )
        db.execSQL(
            "UPDATE sessions SET last_text=? WHERE account_id=? AND (" +
                "LOWER(last_text) LIKE '%omemo encrypted message%' OR last_text LIKE '%OMEMO 加密消息%')",
            arrayOf<Any>("🔒 OMEMO 消息未能加密", accountId)
        )
    }

    fun markRedacted(accountId: String, msgId: String, reason: String = "", by: String = "") {        // 不能把正文改成“消息已撤回”：如果用户刚好发了同样一句文字，界面就分不清哪条是真撤回。
        // 这里清空正文并把 state 标成 redacted，由 UI 用独立的撤回占位样式渲染。
        // 其他客户端可以附带“移除原因/操作人”，保存到 extra 里，长按和占位都能显示。
        val ex = org.json.JSONObject()
        ex.put("redacted", true)
        if (reason.isNotBlank()) ex.put("redactReason", reason.trim())
        if (by.isNotBlank()) ex.put("redactedBy", by)
        writableDatabase.execSQL(
            "UPDATE messages SET kind='notice', body='', state='redacted', extra=? WHERE account_id=? AND msg_id=?",
            arrayOf<Any>(ex.toString(), accountId, msgId)
        )
    }

    /** 按服务器消息 ID 查一条；解密占位替换时用。 */
    fun msgByMsgIdOrNull(accountId: String, msgId: String): Msg? = byMsgId(accountId, msgId)

    /** 按服务器消息 ID 删除一条（只用于替换解密占位，不删正常历史）。 */
    fun deleteByMsgId(accountId: String, msgId: String) {
        if (msgId.isEmpty()) return
        writableDatabase.delete("messages", "account_id=? AND msg_id=?", arrayOf(accountId, msgId))
    }

    fun deleteMessage(accountId: String, id: Long) {
        writableDatabase.delete("messages", "account_id=? AND id=?", arrayOf(accountId, id.toString()))
    }

    /** 导出用：这个账号全部消息，按时间正序。 */
    /** 删除本机这个账号的全部聊天数据（服务器数据不动）。 */
    fun deleteAccount(accountId: String) {
        writableDatabase.execSQL("DELETE FROM messages WHERE account_id=?", arrayOf(accountId))
        writableDatabase.execSQL("DELETE FROM sessions WHERE account_id=?", arrayOf(accountId))
    }

    fun allMessages(accountId: String, limit: Int = 200000): MutableList<Msg> {
        val out = ArrayList<Msg>()
        val c = readableDatabase.rawQuery(
            "SELECT * FROM messages WHERE account_id=? ORDER BY ts ASC LIMIT ?",
            arrayOf(accountId, limit.toString())
        )
        try {
            while (c.moveToNext()) out.add(readMsg(c))
        } finally {
            c.close()
        }
        return out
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
        val text = body.trim()
        val c = readableDatabase.rawQuery(
            "SELECT * FROM messages WHERE account_id=? AND peer_id=? AND outgoing=1" +
                " AND (msg_id IS NULL OR msg_id='') AND ABS(ts-?)<=180000" +
                " ORDER BY ABS(ts-?) LIMIT 20",
            arrayOf(accountId, peerId, ts.toString(), ts.toString())
        )
        try {
            while (c.moveToNext()) {
                val m = readMsg(c)
                // 以前用 instr 包含匹配，先发“好”再发“好吗”会把两条绑错。
                // 这里先比全等；回复消息服务器正文会带“> 引用”前缀，再比去掉前缀后的正文。
                if (text.isEmpty() || m.body.trim() == text || replyBody(m.body) == text) return m
            }
            return null
        } finally {
            c.close()
        }
    }

    /** 去掉 Matrix/XMPP 回复正文前面的引用块，只留用户真正输入的内容。 */
    private fun replyBody(body: String): String {
        val s = body.replace("\r\n", "\n")
        // 只有确实以引用块开头的正文才裁掉前缀，普通消息里本身的空行不能误伤。
        if (!s.trimStart().startsWith(">")) return s.trim()
        val cut = s.indexOf("\n\n")
        return if (cut >= 0) s.substring(cut + 2).trim() else s.trim()
    }

    fun byLocalId(accountId: String, localId: String): Msg? {
        if (localId.isEmpty()) return null
        val c = readableDatabase.rawQuery(
            "SELECT * FROM messages WHERE account_id=? AND local_id=? LIMIT 1",
            arrayOf(accountId, localId)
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

    /** 找最近一条同类型、同正文的消息，用来合并服务器投票回显/重复事件。 */
    fun recentMessage(accountId: String, peerId: String, kind: String, body: String, windowMs: Long): Msg? {
        val c = readableDatabase.rawQuery(
            "SELECT * FROM messages WHERE account_id=? AND peer_id=? AND kind=? AND body=?" +
                " AND ts>=? ORDER BY ts DESC LIMIT 1",
            arrayOf(accountId, peerId, kind, body, (System.currentTimeMillis() - windowMs).toString())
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


    // ---------------- 全文检索 ----------------

    class SearchHit {
        @JvmField var msg: Msg = Msg()
        @JvmField var sessionName: String = ""
        @JvmField var sessionKind: String = ""
    }

    /**
     * 搜索消息。peerId 为空表示全局搜索，否则只搜这个会话。
     * kind 为空表示全部；text 表示非媒体；image/video/file/audio 按类型。
     */
    fun searchMessages(
        accountId: String,
        peerId: String,
        query: String,
        kind: String,
        limit: Int = 300
    ): MutableList<SearchHit> {
        val out = ArrayList<SearchHit>()
        val args = ArrayList<String>()
        val where = StringBuilder("m.account_id=?")
        args.add(accountId)
        if (peerId.isNotEmpty()) {
            where.append(" AND m.peer_id=?")
            args.add(peerId)
        }
        val q = query.trim()
        if (q.isNotEmpty()) {
            where.append(" AND (m.body LIKE ? OR m.sender_name LIKE ? OR m.msg_id LIKE ?)")
            val like = "%" + q.replace("%", "\\%").replace("_", "\\_") + "%"
            args.add(like); args.add(like); args.add(like)
        }
        when (kind) {
            "image", "video", "file", "audio", "poll", "location", "card", "sticker", "call" -> {
                where.append(" AND m.kind=?")
                args.add(kind)
            }
            "link" -> where.append(" AND (m.body LIKE '%http://%' OR m.body LIKE '%https://%')")
            "text" -> where.append(" AND m.kind NOT IN ('image','video','file','audio')")
            "media" -> where.append(" AND m.kind IN ('image','video','file','audio')")
        }
        args.add(limit.toString())
        val sql = "SELECT m.*, s.name AS s_name, s.kind AS s_kind FROM messages m " +
            "LEFT JOIN sessions s ON s.account_id=m.account_id AND s.peer_id=m.peer_id " +
            "WHERE " + where + " ORDER BY m.ts DESC LIMIT ?"
        val c = readableDatabase.rawQuery(sql, args.toTypedArray())
        try {
            while (c.moveToNext()) {
                val hit = SearchHit()
                hit.msg = readMsg(c)
                hit.sessionName = str(c, "s_name")
                hit.sessionKind = str(c, "s_kind")
                out.add(hit)
            }
        } finally {
            c.close()
        }
        return out
    }

    /** 从某条消息的时间点附近取一页，用于搜索结果跳转后不用把几千条全部加载。 */
    fun messagesAround(accountId: String, peerId: String, ts: Long, limit: Int = 80): MutableList<Msg> {
        val out = ArrayList<Msg>()
        val before = limit / 2
        val after = limit - before
        val c = readableDatabase.rawQuery(
            "SELECT * FROM (" +
                "SELECT * FROM messages WHERE account_id=? AND peer_id=? AND ts<=? ORDER BY ts DESC LIMIT ?" +
                ") ORDER BY ts ASC",
            arrayOf(accountId, peerId, ts.toString(), before.toString())
        )
        try {
            while (c.moveToNext()) out.add(readMsg(c))
        } finally {
            c.close()
        }
        val c2 = readableDatabase.rawQuery(
            "SELECT * FROM messages WHERE account_id=? AND peer_id=? AND ts>? ORDER BY ts ASC LIMIT ?",
            arrayOf(accountId, peerId, (ts + 1).toString(), after.toString())
        )
        try {
            while (c2.moveToNext()) out.add(readMsg(c2))
        } finally {
            c2.close()
        }
        return out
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
        m.delivered = c.getInt(c.getColumnIndexOrThrow("delivered")) == 1 || m.readByPeer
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
        // 已读回执只增不减，长群聊会无限长；每 20 次写入保留最近 400 条事件即可。
        val k = accountId + "|" + peerId
        val n = (receiptWrites[k] ?: 0) + 1
        receiptWrites[k] = n
        if (n % 20 == 0) {
            try {
                writableDatabase.execSQL(
                    "DELETE FROM read_receipts WHERE account_id=? AND peer_id=? AND event_id NOT IN (" +
                        "SELECT event_id FROM read_receipts WHERE account_id=? AND peer_id=? " +
                        "GROUP BY event_id ORDER BY MAX(ts) DESC LIMIT 400)",
                    arrayOf<Any>(accountId, peerId, accountId, peerId)
                )
            } catch (_: Exception) {
            }
        }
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
        private const val VERSION = 6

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
