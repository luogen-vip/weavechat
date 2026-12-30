package com.luogen.weavechat.core

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

/**
 * 会话级本地设置：置顶、备注、聊天背景、清除记录时间点。
 *
 * 不塞进 Session.extra，是因为 extra 还要被协议层写入 peer/e2ee 标记；
 * 这里用独立的 SharedPreferences，升级数据库时不会影响旧会话。
 */
class ChatPrefs(ctx: Context) {
    private val sp: SharedPreferences =
        ctx.applicationContext.getSharedPreferences("weavechat-chat", Context.MODE_PRIVATE)

    private fun key(accountId: String, peerId: String): String = accountId + "|" + peerId

    fun pinned(accountId: String, peerId: String): Boolean =
        sp.getBoolean("pin:" + key(accountId, peerId), false)

    fun setPinned(accountId: String, peerId: String, pinned: Boolean) {
        sp.edit().putBoolean("pin:" + key(accountId, peerId), pinned).apply()
    }

    fun remark(accountId: String, peerId: String): String =
        sp.getString("remark:" + key(accountId, peerId), "").orEmpty()

    fun setRemark(accountId: String, peerId: String, remark: String) {
        val k = "remark:" + key(accountId, peerId)
        if (remark.isBlank()) sp.edit().remove(k).apply()
        else sp.edit().putString(k, remark.trim()).apply()
    }

    /** 会话被清除本机记录的时间点；早于它的服务器回填消息不再入库。 */
    fun clearedAt(accountId: String, peerId: String): Long =
        sp.getLong("clear:" + key(accountId, peerId), 0L)

    fun setClearedAt(accountId: String, peerId: String, ts: Long) {
        sp.edit().putLong("clear:" + key(accountId, peerId), ts).apply()
    }

    fun background(accountId: String, peerId: String): String =
        sp.getString("bg:" + key(accountId, peerId), "").orEmpty()

    fun setBackground(accountId: String, peerId: String, uri: String) {
        val k = "bg:" + key(accountId, peerId)
        if (uri.isBlank()) {
            sp.edit().remove(k).apply()
        } else {
            sp.edit().putString(k, uri).apply()
            addBackgroundHistory(uri)
        }
    }

    /** 全局背景；只给“全部聊天”使用，优先级低于单会话背景。 */
    fun globalBackground(): String = sp.getString("bg:global", "").orEmpty()

    fun setGlobalBackground(uri: String) {
        if (uri.isBlank()) sp.edit().remove("bg:global").apply()
        else {
            sp.edit().putString("bg:global", uri).apply()
            addBackgroundHistory(uri)
        }
    }

    fun backgroundHistory(): List<String> {
        val raw = sp.getString("bg:history", "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            val out = ArrayList<String>()
            for (i in 0 until arr.length()) {
                val u = arr.optString(i)
                if (u.isNotEmpty() && !out.contains(u)) out.add(u)
            }
            out
        } catch (_: Exception) {
            ArrayList()
        }
    }

    private fun addBackgroundHistory(uri: String) {
        val list = ArrayList(backgroundHistory())
        list.remove(uri)
        list.add(0, uri)
        while (list.size > 30) list.removeAt(list.size - 1)
        val arr = JSONArray()
        for (u in list) arr.put(u)
        sp.edit().putString("bg:history", arr.toString()).apply()
    }

    fun deleteBackgroundHistory(uri: String) {
        val list = ArrayList(backgroundHistory())
        list.remove(uri)
        val arr = JSONArray()
        for (u in list) arr.put(u)
        sp.edit().putString("bg:history", arr.toString()).apply()
    }

    fun callRingtone(): String = sp.getString("ring:call", "").orEmpty()
    fun setCallRingtone(uri: String) {
        if (uri.isBlank()) sp.edit().remove("ring:call").apply()
        else sp.edit().putString("ring:call", uri).apply()
    }

    fun messageTone(): String = sp.getString("ring:msg", "").orEmpty()
    fun setMessageTone(uri: String) {
        if (uri.isBlank()) sp.edit().remove("ring:msg").apply()
        else sp.edit().putString("ring:msg", uri).apply()
    }

    /** 给通知/调试用的可读数据，不包含任何凭证。 */
    fun dump(accountId: String, peerId: String): JSONObject {
        val o = JSONObject()
        o.put("pinned", pinned(accountId, peerId))
        o.put("remark", remark(accountId, peerId))
        o.put("clearedAt", clearedAt(accountId, peerId))
        o.put("background", background(accountId, peerId))
        return o
    }
}
