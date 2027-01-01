package com.luogen.weavechat.core

import android.content.Context

/**
 * 客户端侧桥接规则。
 *
 * 真正的 XMPP↔Matrix 标准桥接要部署服务端 bridge；织语没有服务器，只能在
 * 本机在线时把收到的消息转发到另一个协议/账号。这里把规则持久化，用户能
 * 明确看到“这个会话正在桥接到哪里”，也能随时关掉。
 */
object BridgeStore {
    private fun sp(c: Context) = c.applicationContext.getSharedPreferences("weavechat-bridge", Context.MODE_PRIVATE)

    /** 返回目标 "accountId|peerId"；没有桥接返回 null。 */
    fun target(c: Context, accountId: String, peerId: String): String? =
        sp(c).getString(key(accountId, peerId), null)

    fun set(c: Context, accountId: String, peerId: String, targetAccount: String, targetPeer: String) {
        if (accountId == targetAccount && peerId == targetPeer) return
        // 同时写入反向规则，两个会话才是真正的双向互通；转发出去的消息是
        // 本账号的 outgoing，不会再次触发 onIncoming，因此不会形成回环。
        sp(c).edit()
            .putString(key(accountId, peerId), targetAccount + "|" + targetPeer)
            .putString(key(targetAccount, targetPeer), accountId + "|" + peerId)
            .apply()
    }

    fun clear(c: Context, accountId: String, peerId: String) {
        val ed = sp(c).edit()
        val target = target(c, accountId, peerId)
        if (target != null) {
            val cut = target.indexOf('|')
            if (cut > 0) ed.remove(key(target.substring(0, cut), target.substring(cut + 1)))
        }
        ed.remove(key(accountId, peerId)).apply()
    }

    fun all(c: Context): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for ((k, v) in sp(c).all) {
            if (v is String && k.startsWith("bridge:")) out[k.removePrefix("bridge:")] = v
        }
        return out
    }

    private fun key(a: String, p: String) = "bridge:" + a + "|" + p
}
