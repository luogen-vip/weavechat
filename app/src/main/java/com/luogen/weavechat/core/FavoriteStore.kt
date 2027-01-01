package com.luogen.weavechat.core

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 消息收藏：保存的是收藏当时的消息快照，不依赖原消息还在不在本机。
 * 用 SharedPreferences 而不是给消息表加列，收藏/取消收藏立即生效，也不会改坏历史消息。
 */
object FavoriteStore {
    private const val PREFS = "weavechat_favorites_v1"
    private const val KEY = "items"

    class Item {
        var accountId: String = ""
        var peerId: String = ""
        var sessionName: String = ""
        var msgKey: String = ""
        var sender: String = ""
        var body: String = ""
        var kind: String = "text"
        var ts: Long = 0
        var savedAt: Long = 0
        var extra: String = ""
        var mediaUrl: String = ""
        var localPath: String = ""
    }

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 列表每次绑定消息都会判断收藏；不能每行都解析一遍 JSON，否则长会话滚动会明显卡顿。 */
    @Volatile private var cachedKeys: Set<String>? = null

    private fun keyOf(accountId: String, msgKey: String) = accountId + "\u0000" + msgKey

    fun all(c: Context): MutableList<Item> {
        val out = ArrayList<Item>()
        val raw = prefs(c).getString(KEY, "[]") ?: "[]"
        try {
            val a = JSONArray(raw)
            for (i in 0 until a.length()) {
                val o = a.optJSONObject(i) ?: continue
                val it = Item()
                it.accountId = o.optString("account")
                it.peerId = o.optString("peer")
                it.sessionName = o.optString("session")
                it.msgKey = o.optString("key")
                it.sender = o.optString("sender")
                it.body = o.optString("body")
                it.kind = o.optString("kind", "text")
                it.ts = o.optLong("ts")
                it.savedAt = o.optLong("saved")
                it.extra = o.optString("extra")
                it.mediaUrl = o.optString("media")
                it.localPath = o.optString("local")
                out.add(it)
            }
        } catch (_: Exception) {
        }
        return out
    }

    fun isFavorite(c: Context, accountId: String, msgKey: String): Boolean {
        var keys = cachedKeys
        if (keys == null) {
            keys = all(c).map { keyOf(it.accountId, it.msgKey) }.toHashSet()
            cachedKeys = keys
        }
        return keys.contains(keyOf(accountId, msgKey))
    }

    fun toggle(c: Context, accountId: String, session: Session, m: Msg, senderName: String): Boolean {
        val key = m.msgId.ifEmpty { m.localId }
        if (key.isEmpty()) return false
        val items = all(c)
        val old = items.indexOfFirst { it.accountId == accountId && it.msgKey == key }
        val nowFavorite: Boolean
        if (old >= 0) {
            items.removeAt(old)
            nowFavorite = false
        } else {
            val it = Item()
            it.accountId = accountId
            it.peerId = session.peerId
            it.sessionName = session.name.ifEmpty { session.peerId }
            it.msgKey = key
            it.sender = senderName
            it.body = m.body
            it.kind = m.kind
            it.ts = m.ts
            it.savedAt = System.currentTimeMillis()
            it.extra = m.extra
            it.mediaUrl = m.mediaUrl
            it.localPath = m.localPath
            items.add(0, it)
            nowFavorite = true
        }
        save(c, items)
        return nowFavorite
    }

    fun remove(c: Context, accountId: String, msgKey: String) {
        val items = all(c)
        items.removeAll { it.accountId == accountId && it.msgKey == msgKey }
        save(c, items)
    }

    private fun save(c: Context, items: MutableList<Item>) {
        val a = JSONArray()
        for (it in items) {
            val o = JSONObject()
            o.put("account", it.accountId)
            o.put("peer", it.peerId)
            o.put("session", it.sessionName)
            o.put("key", it.msgKey)
            o.put("sender", it.sender)
            o.put("body", it.body)
            o.put("kind", it.kind)
            o.put("ts", it.ts)
            o.put("saved", it.savedAt)
            o.put("extra", it.extra)
            o.put("media", it.mediaUrl)
            o.put("local", it.localPath)
            a.put(o)
        }
        prefs(c).edit().putString(KEY, a.toString()).apply()
        cachedKeys = items.map { keyOf(it.accountId, it.msgKey) }.toHashSet()
    }
}
